package com.hiresia.audioplayer.repository

import com.hiresia.audioplayer.model.AudioTrack
import java.text.Normalizer

/**
 * Diapasón: agrupa canciones repetidas: mismo título, mismo artista principal y casi la misma
 * duración (hasta 2 s). Así "en vivo", "remix" o versiones de otra duración no se mezclan.
 */
object DuplicateFinder {
    private const val MAX_DIFF_MS = 2000L
    private val LOSSY = setOf("MP3", "AAC", "OGG", "OPUS", "WMA", "M4A")

    private fun norm(s: String): String {
        val base = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("[\\u0300-\\u036f]"), "")
        return base.replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), "").ifEmpty { s.trim() }
    }

    private fun title(t: AudioTrack) =
        norm(t.title.replace(Regex("[(\\[]\\s*(feat|ft|featuring)\\b[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), ""))

    private fun artist(t: AudioTrack) = norm(MediaRepository.splitArtists(t.artist).firstOrNull() ?: t.artist)

    /** De mejor a peor: sin pérdida, DSD, bits, frecuencia y tamaño del archivo. */
    val byQuality: Comparator<AudioTrack> = compareByDescending<AudioTrack> { it.format.uppercase() !in LOSSY }
        .thenByDescending { it.isDsd }
        .thenByDescending { it.bitDepth }
        .thenByDescending { it.sampleRate }
        .thenByDescending { it.sizeBytes }
        .thenByDescending { it.isLiked }

    fun sameQuality(a: AudioTrack, b: AudioTrack) =
        (a.format.uppercase() in LOSSY) == (b.format.uppercase() in LOSSY) &&
            a.isDsd == b.isDsd && a.bitDepth == b.bitDepth && a.sampleRate == b.sampleRate

    /** Cada grupo viene ordenado con la de mejor calidad primero. */
    fun find(tracks: List<AudioTrack>): List<List<AudioTrack>> {
        val out = mutableListOf<List<AudioTrack>>()
        tracks.filter { it.durationMs > 0 && !it.artist.equals("Unknown Artist", true) }
            .groupBy { title(it) + "|" + artist(it) }.values
            .filter { it.size > 1 }
            .forEach { same ->
                var cur = mutableListOf<AudioTrack>()
                for (t in same.sortedBy { it.durationMs }) {
                    if (cur.isNotEmpty() && t.durationMs - cur.first().durationMs > MAX_DIFF_MS) {
                        if (cur.size > 1) out += cur.sortedWith(byQuality)
                        cur = mutableListOf()
                    }
                    cur += t
                }
                if (cur.size > 1) out += cur.sortedWith(byQuality)
            }
        return out.sortedBy { it.first().title.lowercase() }
    }
}
