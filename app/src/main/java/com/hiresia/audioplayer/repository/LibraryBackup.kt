package com.hiresia.audioplayer.repository

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.util.Log
import com.hiresia.audioplayer.BuildConfig
import com.hiresia.audioplayer.database.HiresiaLibraryDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Diapasón: respaldo en un solo .zip de lo que vive dentro de la app: favoritas, listas,
 * reproducciones, canciones ocultas, correcciones, letras, portadas, fotos y ajustes.
 * No incluye la música. Al restaurar se suma a lo que ya hay; nunca quita nada.
 */
object LibraryBackup {
    private const val TAG = "LibraryBackup"
    private const val MAIN = "respaldo.json"
    private const val TAGS_FILE = "correcciones.json"
    private const val HISTORY = "historial.json"
    private val DIRS = listOf("letras", "portadas", "artistas")
    private val PREFS = listOf("hiresia_audiophile_prefs", "letras_ajuste", "hiresia_sleep_timer")

    // El nivel de volumen no se restaura: un respaldo viejo no debe subir el volumen de golpe.
    private val SKIP_KEYS = setOf("key_software_vol", "key_last_seen_welcome_version_v2")
    private const val MAX_ENTRY = 64L * 1024 * 1024

    data class Summary(val favorites: Int, val playlists: Int, val files: Int)

    private fun pendingFile(ctx: Context) = File(ctx.filesDir, "restauracion_pendiente.json")

    /* ---------------- Crear ---------------- */

    fun export(ctx: Context, dest: Uri): Summary {
        val songs = HiresiaLibraryDatabase.getInstance(ctx).getSongStates()
        val byId = songs.associateBy { it.id }
        val root = JSONObject()
            .put("formato", 1)
            .put("app", BuildConfig.VERSION_NAME)
            .put("fecha", System.currentTimeMillis())

        val arr = JSONArray()
        songs.filter { it.liked || it.plays > 0 || it.lastPlayed > 0 || !it.active }.forEach { arr.put(songJson(it, true)) }
        val lists = JSONArray()
        val playlists = HiresiaLibraryDatabase.getInstance(ctx).getAllPlaylists()
        playlists.forEach { pl ->
            val items = JSONArray()
            pl.trackIds.forEach { id -> byId[id]?.let { items.put(songJson(it, false)) } }
            lists.put(JSONObject().put("nombre", pl.name).put("portada", pl.coverUri).put("canciones", items))
        }
        // Lo que quedó sin encontrar de una restauración anterior también se conserva
        readPending(ctx)?.let { p ->
            p.optJSONArray("canciones")?.let { a -> for (i in 0 until a.length()) arr.put(a.getJSONObject(i)) }
            p.optJSONArray("listas")?.let { a -> for (i in 0 until a.length()) lists.put(a.getJSONObject(i)) }
        }
        root.put("canciones", arr).put("listas", lists)

        val folders = JSONArray()
        HiresiaLibraryDatabase.getInstance(ctx).getFolderSearches().forEach {
            folders.put(JSONObject().put("ruta", it.pathOrUri).put("nombre", it.friendlyName).put("saf", it.isSaf))
        }
        root.put("carpetas", folders)

        val prefsJson = JSONObject()
        PREFS.forEach { name -> prefsJson.put(name, prefsToJson(ctx.getSharedPreferences(name, Context.MODE_PRIVATE))) }
        root.put("ajustes", prefsJson)

        var files = 0
        val out = ctx.contentResolver.openOutputStream(dest, "wt") ?: throw java.io.IOException("No se pudo abrir el archivo")
        ZipOutputStream(out.buffered()).use { zip ->
            fun add(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry()
            }
            add(MAIN, root.toString().toByteArray())
            File(ctx.filesDir, TAGS_FILE).takeIf { it.exists() }?.let { add(TAGS_FILE, it.readBytes()) }
            add(HISTORY, PlayHistory.toJson(ctx).toString().toByteArray())
            for (d in DIRS) File(ctx.filesDir, d).listFiles()?.forEach { f ->
                if (f.isFile && !f.name.endsWith(".none")) { add("$d/${f.name}", f.readBytes()); files++ }
            }
        }
        return Summary(songs.count { it.liked }, playlists.size, files)
    }

    private fun songJson(s: HiresiaLibraryDatabase.SongState, full: Boolean) = JSONObject()
        .put("ruta", s.path).put("titulo", s.title).put("artista", s.artist).put("ms", s.durationMs)
        .apply {
            if (full) put("fav", s.liked).put("veces", s.plays).put("ultima", s.lastPlayed).put("oculta", !s.active)
        }

    private fun prefsToJson(p: SharedPreferences): JSONObject {
        val o = JSONObject()
        for ((k, v) in p.all) {
            if (k in SKIP_KEYS || v == null) continue
            val type = when (v) {
                is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is String -> "s"; else -> continue
            }
            o.put(k, JSONArray().put(type).put(v.toString()))
        }
        return o
    }

    /* ---------------- Restaurar ---------------- */

    /** Lee el .zip completo antes de tocar nada; si no es un respaldo válido, lanza una excepción. */
    fun restore(ctx: Context, src: Uri): Summary {
        var main: JSONObject? = null
        var tags: JSONObject? = null
        var history: JSONArray? = null
        val tmp = File(ctx.cacheDir, "restaurar").apply { deleteRecursively(); mkdirs() }
        try {
            val input = ctx.contentResolver.openInputStream(src) ?: throw java.io.IOException("No se pudo abrir el archivo")
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.isDirectory) continue
                    val dir = e.name.substringBefore('/', "")
                    val name = e.name.substringAfter('/')
                    when {
                        e.name == MAIN -> main = JSONObject(String(readEntry(zip)))
                        e.name == TAGS_FILE -> tags = JSONObject(String(readEntry(zip)))
                        e.name == HISTORY -> history = JSONArray(String(readEntry(zip)))
                        // Solo carpetas conocidas y nombres simples: nada puede escribirse fuera de la app
                        dir in DIRS && name.matches(Regex("[A-Za-z0-9_.-]+")) && !name.startsWith(".") ->
                            File(File(tmp, dir).apply { mkdirs() }, name).writeBytes(readEntry(zip))
                    }
                }
            }
            val root = main?.takeIf { it.optInt("formato") >= 1 } ?: throw IllegalArgumentException("Este archivo no es un respaldo de Diapasón")
            val db = HiresiaLibraryDatabase.getInstance(ctx)

            root.optJSONArray("carpetas")?.let { a ->
                for (i in 0 until a.length()) a.getJSONObject(i).let {
                    val path = it.optString("ruta")
                    if (path.isNotBlank()) db.addOrGetFolderSearch(path, it.optString("nombre"), it.optBoolean("saf"))
                }
            }

            tags?.let { t ->
                val f = File(ctx.filesDir, TAGS_FILE)
                val cur = try { if (f.exists()) JSONObject(f.readText()) else JSONObject() } catch (_: Exception) { JSONObject() }
                for (k in t.keys()) cur.put(k, t.get(k))
                f.writeText(cur.toString(2))
                TagOverrides.invalidate()
            }

            history?.let { PlayHistory.merge(ctx, it) }

            var files = 0
            for (d in DIRS) {
                val target = File(ctx.filesDir, d).apply { mkdirs() }
                File(tmp, d).listFiles()?.forEach { f ->
                    if (d == "portadas") { // una sola portada elegida por álbum
                        val prefix = f.name.substringBefore('_') + "_"
                        target.listFiles()?.filter { it.name.startsWith(prefix) }?.forEach { it.delete() }
                    }
                    f.copyTo(File(target, f.name), overwrite = true); files++
                }
            }

            root.optJSONObject("ajustes")?.let { a ->
                for (name in PREFS) a.optJSONObject(name)?.let { restorePrefs(ctx.getSharedPreferences(name, Context.MODE_PRIVATE), it) }
            }

            val songs = root.optJSONArray("canciones") ?: JSONArray()
            val lists = root.optJSONArray("listas") ?: JSONArray()
            val existing = db.getAllPlaylists().map { it.name.trim() }.toMutableSet()
            var favs = 0
            for (i in 0 until songs.length()) if (songs.getJSONObject(i).optBoolean("fav")) favs++
            for (i in 0 until lists.length()) lists.getJSONObject(i).let {
                val n = it.optString("nombre").trim()
                if (n.isNotEmpty() && existing.add(n)) db.createPlaylist(n, it.optString("portada"))
            }
            pendingFile(ctx).writeText(JSONObject().put("canciones", songs).put("listas", lists).toString())
            applyPending(ctx)
            return Summary(favs, lists.length(), files)
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun readEntry(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            out.write(buf, 0, n)
            if (out.size() > MAX_ENTRY) throw IllegalArgumentException("El archivo contiene datos demasiado grandes")
        }
        return out.toByteArray()
    }

    private fun restorePrefs(p: SharedPreferences, o: JSONObject) {
        val e = p.edit()
        for (k in o.keys()) {
            if (k in SKIP_KEYS) continue
            val a = o.optJSONArray(k) ?: continue
            val v = a.optString(1)
            when (a.optString(0)) {
                "b" -> e.putBoolean(k, v == "true")
                "i" -> v.toIntOrNull()?.let { e.putInt(k, it) }
                "l" -> v.toLongOrNull()?.let { e.putLong(k, it) }
                "f" -> v.toFloatOrNull()?.let { e.putFloat(k, it) }
                "s" -> e.putString(k, v)
            }
        }
        e.commit()
    }

    private fun readPending(ctx: Context): JSONObject? = try {
        pendingFile(ctx).takeIf { it.exists() }?.let { JSONObject(it.readText()) }
    } catch (e: Exception) { Log.w(TAG, "Pendientes ilegibles", e); null }

    /** Guarda favoritas, conteos y listas de canciones que se van a quitar, por si su archivo solo se movió. */
    @Synchronized
    fun remember(ctx: Context, songs: List<HiresiaLibraryDatabase.SongState>) {
        val visible = songs.filter { it.active }
        val byId = visible.associateBy { it.id }
        val p = readPending(ctx) ?: JSONObject()
        val arr = p.optJSONArray("canciones") ?: JSONArray()
        visible.filter { it.liked || it.plays > 0 || it.lastPlayed > 0 }.forEach { arr.put(songJson(it, true)) }
        val lists = p.optJSONArray("listas") ?: JSONArray()
        HiresiaLibraryDatabase.getInstance(ctx).getAllPlaylists().forEach { pl ->
            val items = JSONArray()
            pl.trackIds.forEach { id -> byId[id]?.let { items.put(songJson(it, false)) } }
            if (items.length() > 0) lists.put(JSONObject().put("nombre", pl.name).put("canciones", items))
        }
        if (arr.length() > 0 || lists.length() > 0)
            pendingFile(ctx).writeText(JSONObject().put("canciones", arr).put("listas", lists).toString())
    }

    /** Entradas del respaldo cuya canción todavía no está en la biblioteca. */
    fun pendingCount(ctx: Context): Int {
        val p = readPending(ctx) ?: return 0
        var n = p.optJSONArray("canciones")?.length() ?: 0
        p.optJSONArray("listas")?.let { a -> for (i in 0 until a.length()) n += a.getJSONObject(i).optJSONArray("canciones")?.length() ?: 0 }
        return n
    }

    /**
     * Aplica lo pendiente a las canciones que ya existan en la biblioteca y deja el resto para
     * cuando se escaneen. Se llama cada vez que se carga la biblioteca; sin pendientes no hace nada.
     */
    @Synchronized
    fun applyPending(ctx: Context) {
        val p = readPending(ctx) ?: return
        val db = HiresiaLibraryDatabase.getInstance(ctx)
        val states = db.getSongStates()
        if (states.isEmpty()) return
        val byPath = states.associateBy { it.path }
        val byName = states.groupBy { it.path.substringAfterLast('/').lowercase() }
        val byTitle = states.groupBy { (it.title + "|" + it.artist).lowercase() }

        fun find(o: JSONObject): HiresiaLibraryDatabase.SongState? {
            val path = o.optString("ruta"); val ms = o.optLong("ms")
            byPath[path]?.let { return it }
            // Si la música se movió de carpeta: mismo nombre de archivo o mismos datos, y misma duración
            fun near(l: List<HiresiaLibraryDatabase.SongState>?) =
                l?.filter { Math.abs(it.durationMs - ms) <= 1500 }?.singleOrNull()
            return near(byName[path.substringAfterLast('/').lowercase()])
                ?: near(byTitle[(o.optString("titulo") + "|" + o.optString("artista")).lowercase()])
        }

        val restSongs = JSONArray()
        p.optJSONArray("canciones")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val s = find(o)
                if (s == null) restSongs.put(o)
                else db.mergeSongState(s.id, o.optBoolean("fav"), o.optInt("veces"), o.optLong("ultima"), o.optBoolean("oculta"))
            }
        }
        val restLists = JSONArray()
        val playlists = db.getAllPlaylists()
        val current = playlists.associate { it.id to it.trackIds }.toMutableMap()
        p.optJSONArray("listas")?.let { a ->
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val pl = playlists.firstOrNull { it.name.trim() == o.optString("nombre").trim() } ?: continue
                val items = o.optJSONArray("canciones") ?: continue
                val found = mutableListOf<Long>(); val rest = JSONArray()
                for (j in 0 until items.length()) items.getJSONObject(j).let { x -> find(x)?.let { found += it.id } ?: rest.put(x) }
                if (found.isNotEmpty()) {
                    val ids = ((current[pl.id] ?: emptyList()) + found).distinct()
                    current[pl.id] = ids
                    db.setPlaylistTrackIds(pl.id, ids)
                }
                if (rest.length() > 0) restLists.put(JSONObject(o.toString()).put("canciones", rest))
            }
        }
        if (restSongs.length() == 0 && restLists.length() == 0) pendingFile(ctx).delete()
        else pendingFile(ctx).writeText(JSONObject().put("canciones", restSongs).put("listas", restLists).toString())
    }
}
