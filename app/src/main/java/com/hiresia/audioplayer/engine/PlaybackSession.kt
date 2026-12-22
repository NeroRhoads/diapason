package com.hiresia.audioplayer.engine

import android.content.Context
import android.net.Uri
import android.util.Log
import com.hiresia.audioplayer.model.AudioTrack
import com.hiresia.audioplayer.model.QueueGroup
import com.hiresia.audioplayer.model.QueueGroupType
import com.hiresia.audioplayer.repository.MediaRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Diapasón: recuerda la cola, la canción y el punto donde se quedó, para retomar al volver a abrir. */
object PlaybackSession {
    private const val TAG = "PlaybackSession"

    class Restored(val groups: List<QueueGroup>, val group: Int, val index: Int, val positionMs: Long, val shuffle: Boolean, val repeat: RepeatMode)

    private fun file(ctx: Context) = File(ctx.filesDir, "sesion.json")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("diapason_sesion", Context.MODE_PRIVATE)

    @Synchronized
    fun save(ctx: Context) {
        try {
            val st = AudioPlayerController.playbackState.value
            val t = st.currentTrack ?: return
            val (groups, g, i) = QueueManager.snapshot()
            val arr = JSONArray()
            groups.forEach { q ->
                arr.put(JSONObject().put("nombre", q.name).put("tipo", q.type.name).put("clase", q.kind)
                    .put("lista", q.playlistId ?: -1L).put("ids", q.tracks.joinToString(",") { it.id.toString() }))
            }
            val root = JSONObject().put("grupos", arr).put("grupo", g).put("indice", i)
                .put("aleatorio", st.isShuffle).put("repetir", st.repeatMode.name)
                .put("id", t.id).put("titulo", t.title).put("artista", t.artist).put("album", t.album)
                .put("ruta", t.path).put("portada", t.albumArtUri?.toString() ?: "").put("ms", t.durationMs).put("fav", t.isLiked)
            val tmp = File(ctx.filesDir, "sesion.tmp")
            tmp.writeText(root.toString())
            tmp.renameTo(file(ctx))
            savePosition(ctx, t.id, st.currentPositionMs)
        } catch (e: Exception) { Log.w(TAG, "No se pudo guardar la sesión", e) }
    }

    fun savePosition(ctx: Context, id: Long, ms: Long) {
        prefs(ctx).edit().putLong("id", id).putLong("ms", ms).apply()
    }

    private fun position(ctx: Context, id: Long) = prefs(ctx).let { if (it.getLong("id", -1L) == id) it.getLong("ms", 0L) else 0L }

    private fun read(ctx: Context): JSONObject? = try {
        file(ctx).takeIf { it.exists() }?.let { JSONObject(it.readText()) }
    } catch (e: Exception) { null }

    /** Última canción y su posición, sin cargar la biblioteca (para dibujar el widget). */
    fun peek(ctx: Context): Pair<AudioTrack, Long>? {
        val o = read(ctx) ?: return null
        val id = o.optLong("id", -1L)
        return AudioTrack(
            id = id, title = o.optString("titulo"), artist = o.optString("artista"), album = o.optString("album"),
            path = o.optString("ruta"), durationMs = o.optLong("ms"), isLiked = o.optBoolean("fav"),
            albumArtUri = o.optString("portada").takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
        ) to position(ctx, id)
    }

    /** Bloqueante. Null si no hay sesión o si la canción ya no está en la biblioteca. */
    fun load(ctx: Context): Restored? {
        val o = read(ctx) ?: return null
        return try {
            val byId = MediaRepository.quickTracks(ctx).associateBy { it.id }
            val currentId = o.getLong("id")
            if (currentId !in byId) return null
            val g = o.getInt("grupo"); val i = o.getInt("indice")
            val arr = o.getJSONArray("grupos")
            val groups = mutableListOf<QueueGroup>()
            var newG = -1; var newI = -1
            for (n in 0 until arr.length()) {
                val q = arr.getJSONObject(n)
                val name = q.optString("nombre")
                val tracks = mutableListOf<AudioTrack>()
                q.optString("ids").split(",").forEachIndexed { k, s ->
                    val t = s.toLongOrNull()?.let { byId[it] } ?: return@forEachIndexed
                    if (n == g && k == i) { newG = groups.size; newI = tracks.size }
                    tracks += t.copy(originGroupName = name)
                }
                if (tracks.isNotEmpty()) groups += QueueGroup(
                    name = name, type = QueueGroupType.valueOf(q.optString("tipo", "CUSTOM_TRACKS")), tracks = tracks,
                    playlistId = q.optLong("lista", -1L).takeIf { it >= 0 }, kind = q.optString("clase")
                )
            }
            if (newG < 0 || groups[newG].tracks[newI].id != currentId) return null
            val dur = byId.getValue(currentId).durationMs
            val pos = position(ctx, currentId).let { if (dur > 0 && it > dur - 3000) 0L else it }
            Restored(groups, newG, newI, pos, o.optBoolean("aleatorio"),
                try { RepeatMode.valueOf(o.optString("repetir", "OFF")) } catch (_: Exception) { RepeatMode.OFF })
        } catch (e: Exception) { Log.w(TAG, "Sesión ilegible", e); null }
    }
}
