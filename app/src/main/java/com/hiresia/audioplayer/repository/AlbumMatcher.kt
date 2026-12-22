package com.hiresia.audioplayer.repository

import java.text.Normalizer

/** Diapasón: empareja las canciones de un álbum con las de una edición de MusicBrainz. Sin Android, para poder probarlo aparte. */
object AlbumMatcher {
    class Local(val title: String, val durationMs: Long, val track: Int, val disc: Int)
    class Remote(val title: String, val artists: List<String>, val durationMs: Long, val track: Int, val disc: Int)
    /** sure = se puede marcar sola; si no, se muestra para que el usuario decida. */
    class Match(val remote: Int, val sure: Boolean)

    private val EXTRA = Regex("""\s*[(\[][^)\]]*[)\]]|\s+-\s+.*(remaster|version|edit|mix|live|bonus).*$""", RegexOption.IGNORE_CASE)

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "").replace("&", " and ").replace(Regex("['’‘`´]"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

    fun stripExtra(s: String): String = s.replace(EXTRA, "").trim().ifBlank { s }

    /** MusicBrainz usa comillas y guiones tipográficos; se dejan los normales del teclado. */
    fun plain(s: String): String = s.replace(Regex("[’‘ʼ]"), "'").replace(Regex("[“”]"), "\"")
        .replace(Regex("[‐‑‒–—]"), "-").replace("…", "...").trim()

    private val BONUS = Regex("""\s*(?:[(\[]\s*bonus(?:\s+tracks?)?\s*[)\]]|\s-\s+bonus(?:\s+tracks?)?\s*$)""", RegexOption.IGNORE_CASE)

    /** Quita "(Bonus Track)" y parecidos: es una nota de la tienda, no parte del título. */
    fun stripBonus(s: String): String = s.replace(BONUS, "").trim().ifBlank { s }

    /** Mismo texto con otras mayúsculas. Solo se respeta el del usuario si él ya usa mayúsculas y minúsculas. */
    fun sameButCase(mine: String, theirs: String): Boolean =
        mine == theirs || (mine.equals(theirs, ignoreCase = true) && mine.any { it.isUpperCase() } && mine.any { it.isLowerCase() })

    /** true si vale la pena proponer el cambio. */
    fun worthChange(mine: String, theirs: String): Boolean = !sameButCase(plain(mine), theirs)

    /** Títulos: además, no se propone nada si solo cambia lo que va entre paréntesis ("(live)", "(Remastered)"). */
    fun worthTitle(mine: String, theirs: String): Boolean =
        worthChange(mine, theirs) && !(stripExtra(mine) != mine != (stripExtra(theirs) != theirs) &&
            sameButCase(plain(stripExtra(mine)), stripExtra(theirs)))

    /** Artistas propuestos, o null si no aportan nada. Conserva la escritura del usuario en los que ya tiene. */
    fun newArtists(mine: List<String>, theirs: List<String>): List<String>? {
        if (theirs.isEmpty()) return null
        val out = theirs.map { t -> mine.firstOrNull { sameButCase(plain(it), t) } ?: t }
        return if (out.all { it in mine }) null else out
    }

    fun similarity(a: String, b: String): Double {
        if (a == b) return if (a.isEmpty()) 0.0 else 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length)
                cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length)
    }

    fun titleScore(a: String, b: String): Double = maxOf(
        similarity(norm(a), norm(b)),
        0.92 * similarity(norm(stripExtra(a)), norm(stripExtra(b)))
    )

    private class Pair3(val l: Int, val r: Int, val score: Double, val sure: Boolean)

    fun match(local: List<Local>, remote: List<Remote>): List<Match?> {
        val pairs = mutableListOf<Pair3>()
        for ((i, a) in local.withIndex()) for ((j, b) in remote.withIndex()) {
            val t = titleScore(a.title, b.title)
            val known = a.durationMs > 0 && b.durationMs > 0
            val diff = if (known) kotlin.math.abs(a.durationMs - b.durationMs) / 1000.0 else -1.0
            val samePos = a.track > 0 && a.track == b.track && maxOf(a.disc, 1) == b.disc
            if (t < 0.6 && !(samePos && known && diff <= 3)) continue
            val d = if (!known) 0.4 else if (diff <= 3) 1.0 else if (diff <= 10) 0.6 else 0.0
            val sure = (t >= 0.8 && (!known || diff <= 10)) || (samePos && known && diff <= 2)
            pairs += Pair3(i, j, t * 0.6 + d * 0.3 + (if (samePos) 0.1 else 0.0), sure)
        }
        val out = arrayOfNulls<Match>(local.size)
        val used = HashSet<Int>()
        for (p in pairs.sortedByDescending { it.score }) {
            if (out[p.l] != null || p.r in used) continue
            out[p.l] = Match(p.r, p.sure); used += p.r
        }
        return out.toList()
    }
}
