package com.hiresia.audioplayer.repository

import android.content.Context
import com.hiresia.audioplayer.database.HiresiaLibraryDatabase
import com.hiresia.audioplayer.model.AudioTrack
import kotlin.random.Random

/** Diapasón: listas que se arman solas con lo que se escucha. Todo se calcula en el teléfono. */
object AutoLists {
    private const val DAY = 24L * 3600 * 1000
    const val FORGOTTEN_DAYS = 14

    fun mostPlayed(ctx: Context, tracks: List<AudioTrack>): List<AudioTrack> {
        val plays = HiresiaLibraryDatabase.getInstance(ctx).getSongStates().associate { it.id to it.plays }
        return tracks.filter { (plays[it.id] ?: 0) > 0 }
            .sortedWith(compareByDescending<AudioTrack> { plays[it.id] ?: 0 }.thenByDescending { it.lastTimePlayed })
            .take(50)
    }

    /** Las que sí se han escuchado, pero no en las últimas dos semanas; la más olvidada primero. */
    fun forgotten(tracks: List<AudioTrack>): List<AudioTrack> {
        val limit = System.currentTimeMillis() - FORGOTTEN_DAYS * DAY
        return tracks.filter { it.lastTimePlayed in 1 until limit }.sortedBy { it.lastTimePlayed }.take(50)
    }

    /** 30 canciones que no cambian durante el día: favoritas y más escuchadas, sus artistas y sorpresas. */
    @Synchronized
    fun dailyMix(ctx: Context, tracks: List<AudioTrack>): List<AudioTrack> {
        if (tracks.isEmpty()) return emptyList()
        val prefs = ctx.getSharedPreferences("diapason_mix", Context.MODE_PRIVATE)
        val today = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
        val byId = tracks.associateBy { it.id }
        if (prefs.getString("dia", "") == today) {
            val saved = (prefs.getString("ids", "") ?: "").split(",").mapNotNull { it.toLongOrNull()?.let(byId::get) }
            if (saved.size >= minOf(15, tracks.size)) return saved
        }
        val rnd = Random(today.toLong())
        val size = 30
        val picked = LinkedHashMap<Long, AudioTrack>()
        val perArtist = HashMap<String, Int>()
        fun artist(t: AudioTrack) = (MediaRepository.splitArtists(t.artist).firstOrNull() ?: t.artist).lowercase()
        fun add(from: List<AudioTrack>, upTo: Int, maxPerArtist: Int) {
            for (t in from.shuffled(rnd)) {
                if (picked.size >= upTo) return
                val a = artist(t)
                if (t.id in picked || (perArtist[a] ?: 0) >= maxPerArtist) continue
                picked[t.id] = t
                perArtist[a] = (perArtist[a] ?: 0) + 1
            }
        }
        val loved = (tracks.filter { it.isLiked } + mostPlayed(ctx, tracks)).distinctBy { it.id }
        val artists = loved.map { artist(it) }.toSet()
        val notRecent = tracks.filter { it.lastTimePlayed < System.currentTimeMillis() - 3 * DAY }
        add(loved, 10, 3)
        add(notRecent.filter { artist(it) in artists }, 20, 3)
        add(notRecent, size, 3)
        add(tracks, size, Int.MAX_VALUE)
        val mix = picked.values.shuffled(rnd)
        prefs.edit().putString("dia", today).putString("ids", mix.joinToString(",") { it.id.toString() }).apply()
        return mix
    }
}
