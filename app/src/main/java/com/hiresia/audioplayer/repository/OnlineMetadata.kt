package com.hiresia.audioplayer.repository

import android.content.Context
import android.util.Log
import com.hiresia.audioplayer.BuildConfig
import com.hiresia.audioplayer.model.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Diapasón: correcciones de etiquetas guardadas en la app (sin tocar los archivos)
 * y consultas a MusicBrainz / Wikidata / Wikimedia Commons.
 */
object TagOverrides {
    /** track, disc y year en 0 = se usa lo que trae el archivo. */
    data class Override(
        val title: String?, val artist: String?, val album: String?,
        val track: Int = 0, val disc: Int = 0, val year: Int = 0
    )

    private var cache: MutableMap<String, Override>? = null

    private fun file(ctx: Context) = File(ctx.filesDir, "correcciones.json")

    @Synchronized
    private fun load(ctx: Context): MutableMap<String, Override> {
        cache?.let { return it }
        val map = mutableMapOf<String, Override>()
        try {
            val f = file(ctx)
            if (f.exists()) {
                val root = JSONObject(f.readText())
                for (k in root.keys()) {
                    val o = root.getJSONObject(k)
                    map[k] = Override(o.optString("title").ifBlank { null }, o.optString("artist").ifBlank { null }, o.optString("album").ifBlank { null },
                        o.optInt("track"), o.optInt("disc"), o.optInt("year"))
                }
            }
        } catch (e: Exception) { Log.w("TagOverrides", "No se pudo leer correcciones", e) }
        cache = map
        return map
    }

    @Synchronized
    private fun save(ctx: Context, map: Map<String, Override>) {
        val root = JSONObject()
        for ((k, v) in map) {
            root.put(k, JSONObject().apply {
                put("title", v.title ?: ""); put("artist", v.artist ?: ""); put("album", v.album ?: "")
                if (v.track > 0) put("track", v.track)
                if (v.disc > 0) put("disc", v.disc)
                if (v.year > 0) put("year", v.year)
            })
        }
        file(ctx).writeText(root.toString(2))
    }

    private fun key(t: AudioTrack) = t.rawPath.ifEmpty { t.path }

    /** Obliga a releer el archivo (después de restaurar un respaldo). */
    @Synchronized
    fun invalidate() { cache = null }

    fun get(ctx: Context, t: AudioTrack): Override? = load(ctx)[key(t)]

    fun set(ctx: Context, t: AudioTrack, o: Override?) {
        val map = load(ctx)
        if (o == null) map.remove(key(t)) else map[key(t)] = o
        save(ctx, map)
    }

    /** Varias a la vez, guardando el archivo una sola vez. null = quitar la corrección. */
    @Synchronized
    fun setAll(ctx: Context, items: Map<AudioTrack, Override?>) {
        val map = load(ctx)
        for ((t, o) in items) if (o == null) map.remove(key(t)) else map[key(t)] = o
        save(ctx, map)
    }

    fun apply(ctx: Context, tracks: List<AudioTrack>): List<AudioTrack> {
        val map = load(ctx)
        if (map.isEmpty()) return tracks
        return tracks.map { t ->
            val o = map[key(t)] ?: return@map t
            t.copy(title = o.title ?: t.title, artist = o.artist ?: t.artist, album = o.album ?: t.album,
                trackNumber = if (o.track > 0) o.track else t.trackNumber,
                discNumber = if (o.disc > 0) o.disc else t.discNumber,
                year = if (o.year > 0) o.year else t.year)
        }
    }
}

/** Diapasón: portadas elegidas por álbum, guardadas en la app (no tocan los archivos). */
object AlbumCovers {
    private fun dir(ctx: Context) = File(ctx.filesDir, "portadas").apply { mkdirs() }
    private fun key(album: String) = album.trim().lowercase().hashCode().toUInt().toString(16)

    fun find(ctx: Context, album: String): File? {
        val k = key(album) + "_"
        return dir(ctx).listFiles()?.filter { it.name.startsWith(k) && it.length() > 0 }?.maxByOrNull { it.lastModified() }
    }

    fun has(ctx: Context, album: String) = find(ctx, album) != null

    fun save(ctx: Context, album: String, bytes: ByteArray) {
        clear(ctx, album)
        // Nombre con la hora para que las imágenes en caché se actualicen
        File(dir(ctx), key(album) + "_" + System.currentTimeMillis() + ".jpg").writeBytes(bytes)
    }

    fun clear(ctx: Context, album: String) {
        val k = key(album) + "_"
        dir(ctx).listFiles()?.filter { it.name.startsWith(k) }?.forEach { it.delete() }
    }

    fun apply(ctx: Context, tracks: List<AudioTrack>): List<AudioTrack> {
        val files = dir(ctx).listFiles()
        if (files.isNullOrEmpty()) return tracks
        val cache = HashMap<String, File?>()
        return tracks.map { t ->
            val f = cache.getOrPut(t.album.trim().lowercase()) { find(ctx, t.album) }
            if (f != null) t.copy(albumArtUri = android.net.Uri.fromFile(f)) else t
        }
    }
}

object MusicBrainz {
    private const val TAG = "MusicBrainz"
    private val userAgent get() = "Diapason/${BuildConfig.VERSION_NAME} ( https://github.com/NeroRhoads )"

    // MusicBrainz pide como máximo 1 petición por segundo desde cada IP.
    private val mbLock = Mutex()
    private var lastMbCall = 0L

    data class Recording(val title: String, val artist: String, val album: String, val year: String)

    /** Diapasón: true si la última consulta falló por la red (sin conexión, servidor caído). */
    @Volatile var lastNetworkFailed = false

    /** Causa del último fallo: código HTTP, 0 = sin conexión, -1 = tardó demasiado, -2 = otro error de red. */
    @Volatile private var lastFailure = 0
    @Volatile private var service = "MusicBrainz"

    /** Mensaje honesto para el usuario según lo que falló. */
    fun failureMessage(): String = when (lastFailure) {
        0 -> "No hay conexión a Internet"
        -1 -> "$service tardó demasiado en responder; intenta de nuevo"
        -2 -> "Se cortó la conexión con $service; intenta de nuevo"
        429, 502, 503, 504 -> "$service está saturado (error $lastFailure); no es tu conexión, intenta más tarde"
        else -> "$service respondió con el error $lastFailure"
    }

    /** Avisa en qué intento va, cuando hay que repetir una consulta. */
    var onRetry: ((Int, Int) -> Unit)? = null

    // Respuestas recientes: cambiar de edición o reintentar no vuelve a gastar consultas
    private val recent = object : LinkedHashMap<String, String>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, String>?) = size > 20
    }

    private fun httpGet(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 25000
            setRequestProperty("User-Agent", userAgent)
            setRequestProperty("Accept", "application/json")
        }
        return try {
            val code = conn.responseCode
            if (code in 200..299) conn.inputStream.bufferedReader().use { it.readText() }
            else { if (code != 404) { lastNetworkFailed = true; lastFailure = code }; null }
        } catch (e: Exception) {
            Log.w(TAG, "GET falló: $url", e)
            lastNetworkFailed = true
            lastFailure = when (e) {
                is java.net.UnknownHostException -> 0
                is java.net.SocketTimeoutException -> -1
                else -> -2
            }
            null
        } finally { conn.disconnect() }
    }

    /**
     * MusicBrainz contesta 503 cuando está saturado o cuando se le pregunta muy seguido.
     * A fines de 2026 su servidor rechaza buena parte de las consultas, así que se insiste con pausas.
     */
    private suspend fun mbGet(url: String, tries: Int = 8): String? = mbLock.withLock {
        recent[url]?.let { return@withLock it }
        service = "MusicBrainz"
        var slow = 0
        for (n in 1..tries) {
            val gap = if (n == 1) 1200L else 2500L + (0..1000).random()
            val wait = gap - (System.currentTimeMillis() - lastMbCall)
            if (wait > 0) delay(wait)
            lastNetworkFailed = false
            val r = try { withContext(Dispatchers.IO) { httpGet(url) } } finally { lastMbCall = System.currentTimeMillis() }
            // Saturado, a veces contesta "sin resultados" en vez de un error: eso no se recuerda
            if (r != null) { if (!r.contains("\"count\":0,")) recent[url] = r; return@withLock r }
            if (lastFailure == -1 && ++slow >= 2) return@withLock null
            val again = lastNetworkFailed && (lastFailure == -1 || lastFailure == -2 || lastFailure == 429 || lastFailure >= 500)
            if (!again) return@withLock null
            // Las fotos de artista (2 intentos) van en segundo plano y no se anuncian
            if (n < tries && tries > 2) onRetry?.invoke(n + 1, tries)
        }
        null
    }

    private fun q(v: String) = "\"" + v.replace("\"", "") + "\""
    private fun enc(v: String) = URLEncoder.encode(v, "UTF-8")

    /** Busca grabaciones por título y artista. */
    suspend fun searchRecordings(title: String, artist: String): List<Recording> {
        lastNetworkFailed = false
        val query = buildString {
            append("recording:").append(q(title))
            if (artist.isNotBlank()) append(" AND artist:").append(q(artist.substringBefore(";").trim()))
        }
        val body = mbGet("https://musicbrainz.org/ws/2/recording?fmt=json&limit=10&query=" + enc(query)) ?: return emptyList()
        val out = mutableListOf<Recording>()
        try {
            val arr = JSONObject(body).optJSONArray("recordings") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                val credits = r.optJSONArray("artist-credit")
                val names = mutableListOf<String>()
                if (credits != null) for (j in 0 until credits.length()) {
                    val c = credits.getJSONObject(j)
                    names.add(c.optString("name").ifBlank { c.optJSONObject("artist")?.optString("name") ?: "" })
                }
                val rel = r.optJSONArray("releases")?.optJSONObject(0)
                val rec = Recording(
                    title = r.optString("title"),
                    artist = names.filter { it.isNotBlank() }.joinToString("; "),
                    album = rel?.optString("title") ?: "",
                    year = (rel?.optString("date") ?: r.optString("first-release-date")).take(4)
                )
                if (rec.title.isNotBlank() && out.none { it == rec }) out.add(rec)
            }
        } catch (e: Exception) { Log.w(TAG, "Respuesta inválida", e) }
        return out
    }

    /* ---------------- Ediciones de un álbum ---------------- */

    class Release(
        val id: String, val title: String, val artist: String, val year: String, val country: String,
        val format: String, val trackCount: Int, val discs: Int, val official: Boolean, val note: String
    ) {
        fun withDiscs(n: Int) = Release(id, title, artist, year, country, format, trackCount, n, official, note)
    }

    private fun creditNames(credits: org.json.JSONArray?): List<String> {
        val names = mutableListOf<String>()
        if (credits != null) for (j in 0 until credits.length()) {
            val c = credits.optJSONObject(j) ?: continue
            val n = c.optString("name").ifBlank { c.optJSONObject("artist")?.optString("name") ?: "" }
            if (n.isNotBlank()) names += AlbumMatcher.plain(n)
        }
        return names.distinct()
    }

    private suspend fun queryReleases(album: String, artist: String): List<Release> {
        val query = "release:" + q(album) + if (artist.isNotBlank()) " AND artist:" + q(artist) else ""
        val body = mbGet("https://musicbrainz.org/ws/2/release?fmt=json&limit=25&query=" + enc(query)) ?: return emptyList()
        val out = mutableListOf<Release>()
        try {
            val arr = JSONObject(body).optJSONArray("releases") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                if (r.optInt("score") < 60) continue
                val media = r.optJSONArray("media")
                val formats = (0 until (media?.length() ?: 0)).mapNotNull { media?.optJSONObject(it) }
                if (formats.isNotEmpty() && formats.all { it.optString("format").contains("DVD") || it.optString("format").contains("Blu-ray") }) continue
                out += Release(
                    r.optString("id"), AlbumMatcher.plain(r.optString("title")), creditNames(r.optJSONArray("artist-credit")).joinToString("; "),
                    r.optString("date").take(4), r.optString("country"), formats.firstOrNull()?.optString("format") ?: "",
                    r.optInt("track-count"), formats.size.coerceAtLeast(1), r.optString("status").let { it.isBlank() || it == "Official" },
                    r.optString("disambiguation")
                )
            }
        } catch (e: Exception) { Log.w(TAG, "Respuesta inválida", e) }
        return out.filter { it.id.isNotBlank() && it.title.isNotBlank() && it.trackCount > 0 }
    }

    /** Ediciones de un álbum. Si el nombre trae "(Deluxe…)" o similar, también busca sin eso. */
    suspend fun searchReleases(album: String, artist: String): List<Release> {
        lastNetworkFailed = false
        var found = queryReleases(album, artist)
        val short = AlbumMatcher.stripExtra(album)
        if (found.size < 5 && short != album && !lastNetworkFailed) found = found + queryReleases(short, artist)
        return found.distinctBy { it.id }.distinctBy { listOf(it.title, it.year, it.country, it.format, it.trackCount, it.note) }
    }

    /* ---- Respaldo: iTunes. Solo se usa cuando el usuario toca el botón. ---- */

    private const val IT = "itunes:"
    private val FEAT = Regex("""\s*[(\[](?:feat|ft)\.?\s+([^)\]]+)[)\]]""", RegexOption.IGNORE_CASE)
    fun isItunes(r: Release) = r.id.startsWith(IT)
    private fun store() = java.util.Locale.getDefault().country.takeIf { it.length == 2 } ?: "US"

    private suspend fun itGet(url: String): String? {
        recent[url]?.let { return it }
        lastNetworkFailed = false
        service = "iTunes"
        return withContext(Dispatchers.IO) { httpGet(url) }?.also { recent[url] = it }
    }

    suspend fun searchItunes(album: String, artist: String): List<Release> {
        val out = mutableListOf<Release>()
        for (term in listOf(album, AlbumMatcher.stripExtra(album)).distinct()) {
            val body = itGet("https://itunes.apple.com/search?media=music&entity=album&limit=25&country=${store()}&term=" + enc("$artist $term".trim())) ?: break
            try {
                val arr = JSONObject(body).optJSONArray("results") ?: continue
                for (i in 0 until arr.length()) {
                    val r = arr.getJSONObject(i)
                    val id = r.optLong("collectionId")
                    val title = AlbumMatcher.plain(r.optString("collectionName")).removeSuffix(" - Single").removeSuffix(" - EP")
                    if (id <= 0 || title.isBlank() || r.optInt("trackCount") <= 0) continue
                    if (AlbumMatcher.titleScore(album, title) < 0.5) continue
                    out += Release(IT + id, title, AlbumMatcher.plain(r.optString("artistName")), r.optString("releaseDate").take(4), "",
                        "iTunes", r.optInt("trackCount"), 1, true,
                        if (r.optString("collectionExplicitness") == "cleaned") "versión censurada" else "")
                }
            } catch (e: Exception) { Log.w(TAG, "Respuesta inválida", e) }
            if (out.size >= 3) break
        }
        return out.distinctBy { it.id }
    }

    private suspend fun itunesTracks(id: String): List<AlbumMatcher.Remote> {
        val body = itGet("https://itunes.apple.com/lookup?entity=song&limit=200&country=${store()}&id=$id") ?: return emptyList()
        val out = mutableListOf<AlbumMatcher.Remote>()
        try {
            val arr = JSONObject(body).optJSONArray("results") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val t = arr.getJSONObject(i)
                if (t.optString("wrapperType") != "track" || t.optString("kind") != "song") continue
                val raw = AlbumMatcher.plain(t.optString("trackName"))
                val artists = mutableListOf(AlbumMatcher.plain(t.optString("artistName")))
                // "Título (feat. X)": X pasa a los artistas; si son varios juntos no se adivina cómo separarlos
                FEAT.find(raw)?.groupValues?.get(1)?.trim()?.let { if (!it.contains("&") && !it.contains(",")) artists += it }
                val title = AlbumMatcher.stripBonus(raw.replace(FEAT, "").trim())
                if (title.isBlank()) continue
                out += AlbumMatcher.Remote(title, artists.filter { it.isNotBlank() }.distinct(), t.optLong("trackTimeMillis"),
                    t.optInt("trackNumber"), t.optInt("discNumber", 1).coerceAtLeast(1))
            }
        } catch (e: Exception) { Log.w(TAG, "Respuesta inválida", e) }
        return out.sortedWith(compareBy({ it.disc }, { it.track }))
    }

    /** Año en que salió el disco por primera vez; el de la edición puede ser el de una reedición. */
    val originalYear = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /** Canciones de una edición, en orden. */
    suspend fun releaseTracks(id: String): List<AlbumMatcher.Remote> {
        if (id.startsWith(IT)) return itunesTracks(id.removePrefix(IT))
        lastNetworkFailed = false
        val body = mbGet("https://musicbrainz.org/ws/2/release/$id?fmt=json&inc=recordings+artist-credits+release-groups") ?: return emptyList()
        val out = mutableListOf<AlbumMatcher.Remote>()
        try {
            val root = JSONObject(body)
            root.optJSONObject("release-group")?.optString("first-release-date")?.take(4)?.toIntOrNull()?.let { originalYear[id] = it }
            val media = root.optJSONArray("media") ?: return emptyList()
            for (m in 0 until media.length()) {
                val disc = media.getJSONObject(m)
                val list = disc.optJSONArray("tracks") ?: continue
                for (i in 0 until list.length()) {
                    val t = list.getJSONObject(i)
                    val rec = t.optJSONObject("recording")
                    val title = t.optString("title").ifBlank { rec?.optString("title") ?: "" }
                    if (title.isBlank()) continue
                    out += AlbumMatcher.Remote(
                        AlbumMatcher.stripBonus(AlbumMatcher.plain(title)), creditNames(t.optJSONArray("artist-credit") ?: rec?.optJSONArray("artist-credit")),
                        t.optLong("length").takeIf { it > 0 } ?: rec?.optLong("length") ?: 0L,
                        t.optInt("position", i + 1), disc.optInt("position", m + 1)
                    )
                }
            }
        } catch (e: Exception) { Log.w(TAG, "Respuesta inválida", e) }
        return out
    }

    /* ---------------- Portadas (Cover Art Archive) ---------------- */

    private fun httpGetBytes(url: String): ByteArray? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000; readTimeout = 20000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", userAgent)
        }
        return try {
            var c = conn
            var hops = 0
            while (c.responseCode in 300..399 && hops < 5) {
                val loc = c.getHeaderField("Location") ?: break
                c.disconnect()
                c = (URL(URL(c.url, loc).toString()).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000; readTimeout = 20000
                    setRequestProperty("User-Agent", userAgent)
                }
                hops++
            }
            if (c.responseCode in 200..299) c.inputStream.use { it.readBytes() } else null
        } catch (e: Exception) { Log.w(TAG, "Descarga falló: $url", e); lastNetworkFailed = true; null } finally { conn.disconnect() }
    }

    data class CoverResult(val title: String, val artist: String, val bytes: ByteArray)

    /** Busca el álbum en MusicBrainz y descarga su portada (1200 px) del Cover Art Archive. */
    suspend fun findAlbumCover(album: String, artist: String): CoverResult? {
        lastNetworkFailed = false
        val query = buildString {
            append("releasegroup:").append(q(album))
            val a = artist.substringBefore(";").trim()
            if (a.isNotBlank() && !a.equals("Unknown Artist", true)) append(" AND artist:").append(q(a))
        }
        val body = mbGet("https://musicbrainz.org/ws/2/release-group?fmt=json&limit=5&query=" + enc(query)) ?: return null
        val groups = try { JSONObject(body).optJSONArray("release-groups") } catch (e: Exception) { null } ?: return null
        for (i in 0 until groups.length()) {
            val g = groups.getJSONObject(i)
            if (g.optInt("score") < 80) continue
            val id = g.optString("id")
            if (id.isBlank()) continue
            val credits = g.optJSONArray("artist-credit")
            val names = mutableListOf<String>()
            if (credits != null) for (j in 0 until credits.length()) names.add(credits.getJSONObject(j).optString("name"))
            val bytes = withContext(Dispatchers.IO) { httpGetBytes("https://coverartarchive.org/release-group/$id/front-1200") }
            if (bytes != null && bytes.size > 1000) {
                return CoverResult(g.optString("title"), names.filter { it.isNotBlank() }.joinToString("; "), bytes)
            }
        }
        return null
    }

    /* ---------------- Fotos de artistas ---------------- */

    /** Borra la foto guardada y la marca de "sin foto" para volver a buscarla. */
    fun forgetPhoto(ctx: Context, name: String) {
        val k = photoKey(name)
        photoDir(ctx).listFiles()?.filter { it.name.startsWith("$k.") }?.forEach { it.delete() }
    }

    private fun photoDir(ctx: Context) = File(ctx.filesDir, "artistas").apply { mkdirs() }
    private fun photoKey(name: String) = name.trim().lowercase().hashCode().toUInt().toString(16)

    /** Diapasón: guarda como foto del artista una imagen elegida por el usuario. */
    fun saveCustomPhoto(ctx: Context, name: String, jpeg: ByteArray) {
        forgetPhoto(ctx, name)
        File(photoDir(ctx), photoKey(name) + ".jpg").writeBytes(jpeg)
        File(photoDir(ctx), photoKey(name) + ".propia").writeText("1")
    }

    fun isCustomPhoto(ctx: Context, name: String) = File(photoDir(ctx), photoKey(name) + ".propia").exists()

    /** Foto ya descargada, si existe. */
    fun cachedPhoto(ctx: Context, name: String): File? {
        val f = File(photoDir(ctx), photoKey(name) + ".jpg")
        return if (f.exists() && f.length() > 0) f else null
    }

    private val inFlight = mutableSetOf<String>()

    /**
     * Busca la foto: MusicBrainz (artista) -> Wikidata (P18) -> Wikimedia Commons.
     * Si no hay foto, lo recuerda 30 días para no volver a preguntar.
     */
    suspend fun fetchArtistPhoto(ctx: Context, name: String, refresh: Boolean = false): File? {
        if (name.isBlank() || name.equals("Unknown Artist", true)) return null
        if (!refresh) cachedPhoto(ctx, name)?.let { return it }
        val dir = photoDir(ctx)
        val key = photoKey(name)
        val none = File(dir, "$key.none")
        if (none.exists() && System.currentTimeMillis() - none.lastModified() < 30L * 24 * 3600 * 1000) return null
        synchronized(inFlight) { if (!inFlight.add(key)) return null }
        lastNetworkFailed = false
        try {
            val search = mbGet("https://musicbrainz.org/ws/2/artist?fmt=json&limit=3&query=" + enc("artist:" + q(name)), tries = 2) ?: return null
            val artists = JSONObject(search).optJSONArray("artists")
            var mbid: String? = null
            if (artists != null) for (i in 0 until artists.length()) {
                val a = artists.getJSONObject(i)
                if (a.optInt("score") >= 90 && a.optString("name").equals(name, true)) { mbid = a.optString("id"); break }
            }
            if (mbid == null) { none.writeText(""); return null }
            val detail = mbGet("https://musicbrainz.org/ws/2/artist/$mbid?fmt=json&inc=url-rels", tries = 2) ?: return null
            val rels = JSONObject(detail).optJSONArray("relations")
            var qid: String? = null
            if (rels != null) for (i in 0 until rels.length()) {
                val r = rels.getJSONObject(i)
                if (r.optString("type") == "wikidata") {
                    qid = r.optJSONObject("url")?.optString("resource")?.substringAfterLast("/")
                    break
                }
            }
            if (qid.isNullOrBlank()) { none.writeText(""); return null }
            val wd = withContext(Dispatchers.IO) { httpGet("https://www.wikidata.org/wiki/Special:EntityData/$qid.json") } ?: return null
            val entity = JSONObject(wd).optJSONObject("entities")?.optJSONObject(qid)
            val fileName = entity
                ?.optJSONObject("claims")?.optJSONArray("P18")?.optJSONObject(0)
                ?.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optString("value")
            // Si Wikidata no tiene foto, probar la imagen principal (libre) del artículo de Wikipedia
            val imgUrl = if (!fileName.isNullOrBlank()) {
                "https://commons.wikimedia.org/wiki/Special:FilePath/" +
                    enc(fileName.replace(' ', '_')).replace("+", "%20") + "?width=960"
            } else {
                val links = entity?.optJSONObject("sitelinks")
                var found: String? = null
                for (wiki in listOf("eswiki" to "es", "enwiki" to "en")) {
                    val title = links?.optJSONObject(wiki.first)?.optString("title")
                    if (title.isNullOrBlank()) continue
                    val api = "https://${wiki.second}.wikipedia.org/w/api.php?action=query&format=json&prop=pageimages&piprop=thumbnail&pithumbsize=960&titles=" + enc(title)
                    val body = withContext(Dispatchers.IO) { httpGet(api) } ?: continue
                    val pages = try { JSONObject(body).optJSONObject("query")?.optJSONObject("pages") } catch (e: Exception) { null }
                    if (pages != null) for (k in pages.keys()) {
                        val src = pages.optJSONObject(k)?.optJSONObject("thumbnail")?.optString("source")
                        if (!src.isNullOrBlank()) { found = src; break }
                    }
                    if (found != null) break
                }
                found
            }
            if (imgUrl.isNullOrBlank()) { none.writeText(""); return null }
            val out = File(dir, "$key.jpg")
            val ok = withContext(Dispatchers.IO) {
                try {
                    val conn = (URL(imgUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000; readTimeout = 15000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", userAgent)
                    }
                    try {
                        if (conn.responseCode in 200..299) {
                            conn.inputStream.use { inp -> out.outputStream().use { inp.copyTo(it) } }
                            out.length() > 0
                        } else false
                    } finally { conn.disconnect() }
                } catch (e: Exception) { Log.w(TAG, "Descarga de foto falló", e); false }
            }
            return if (ok) out else null
        } catch (e: Exception) {
            Log.w(TAG, "Foto de $name falló", e)
            return null
        } finally {
            synchronized(inFlight) { inFlight.remove(key) }
        }
    }
}
