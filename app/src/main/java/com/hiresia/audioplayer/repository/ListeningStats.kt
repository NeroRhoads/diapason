package com.hiresia.audioplayer.repository

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Diapasón: cuentas de "Tu música". Sin Android, para poder probarlo aparte. */
object ListeningStats {
    enum class Span { WEEK, MONTH, YEAR, ALL }
    class Play(val start: Long, val path: String, val title: String, val artist: String, val album: String, val ms: Long, val counted: Boolean)
    /** to no se incluye. */
    class Range(val from: LocalDate, val to: LocalDate) {
        fun millis(zone: ZoneId) = from.atStartOfDay(zone).toInstant().toEpochMilli() until to.atStartOfDay(zone).toInstant().toEpochMilli()
        val days get() = ChronoUnit.DAYS.between(from, to).toInt()
    }
    class Bar(val label: String, val ms: Long)
    class Top(val name: String, val sub: String, val ms: Long, val plays: Int, val sample: Play)

    private val MONTHS = listOf("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre")
    private fun short(d: LocalDate) = MONTHS[d.monthValue - 1].take(3)

    fun range(span: Span, back: Int, today: LocalDate, first: LocalDate): Range = when (span) {
        Span.WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).minusWeeks(back.toLong()).let { Range(it, it.plusWeeks(1)) }
        Span.MONTH -> today.withDayOfMonth(1).minusMonths(back.toLong()).let { Range(it, it.plusMonths(1)) }
        Span.YEAR -> today.withDayOfYear(1).minusYears(back.toLong()).let { Range(it, it.plusYears(1)) }
        Span.ALL -> Range(first, today.plusDays(1))
    }

    fun label(span: Span, r: Range): String {
        val end = r.to.minusDays(1)
        return when (span) {
            Span.WEEK -> if (r.from.month == end.month) "${r.from.dayOfMonth} – ${end.dayOfMonth} ${short(end)}"
                else "${r.from.dayOfMonth} ${short(r.from)} – ${end.dayOfMonth} ${short(end)}"
            Span.MONTH -> MONTHS[r.from.monthValue - 1].replaceFirstChar { it.uppercase() } + " ${r.from.year}"
            Span.YEAR -> "${r.from.year}"
            Span.ALL -> "Desde el ${r.from.dayOfMonth} ${short(r.from)} ${r.from.year}"
        }
    }

    fun day(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

    fun bars(span: Span, r: Range, plays: List<Play>, zone: ZoneId): List<Bar> {
        val byDay = HashMap<LocalDate, Long>()
        for (p in plays) byDay.merge(day(p.start, zone), p.ms, Long::plus)
        fun months(year: Int) = (1..12).map { m -> Bar(MONTHS[m - 1].take(1).uppercase(), byDay.entries.sumOf { (d, v) -> if (d.year == year && d.monthValue == m) v else 0L }) }
        return when (span) {
            Span.WEEK -> listOf("Lu", "Ma", "Mi", "Ju", "Vi", "Sá", "Do").mapIndexed { i, l -> Bar(l, byDay[r.from.plusDays(i.toLong())] ?: 0L) }
            Span.MONTH -> (0 until r.days).map { i -> Bar(if (i % 7 == 0) "${i + 1}" else "", byDay[r.from.plusDays(i.toLong())] ?: 0L) }
            Span.YEAR -> months(r.from.year)
            Span.ALL -> {
                val last = r.to.minusDays(1).year
                if (last == r.from.year) months(last)
                else (r.from.year..last).map { y -> Bar("$y", byDay.entries.sumOf { (d, v) -> if (d.year == y) v else 0L }) }
            }
        }
    }

    /** Días con música y días transcurridos del periodo (sin contar los que aún no llegan ni los anteriores al historial). */
    fun activeDays(r: Range, plays: List<Play>, zone: ZoneId, today: LocalDate, first: LocalDate): Pair<Int, Int> {
        val from = maxOf(r.from, first); val to = minOf(r.to, today.plusDays(1))
        return plays.map { day(it.start, zone) }.distinct().size to ChronoUnit.DAYS.between(from, to).toInt().coerceAtLeast(1)
    }

    /**
     * Con qué parte del periodo anterior comparar, en milisegundos. Si el actual va a medias, se compara
     * hasta el mismo punto. null si el historial no cubre completo el periodo anterior.
     */
    fun previous(span: Span, back: Int, today: LocalDate, first: LocalDate, now: Long, zone: ZoneId): LongRange? {
        if (span == Span.ALL) return null
        val prev = range(span, back + 1, today, first)
        if (first > prev.from) return null
        val p = prev.millis(zone)
        if (back > 0) return p
        val elapsed = now - range(span, 0, today, first).millis(zone).first
        return p.first..minOf(p.last, p.first + elapsed)
    }

    fun songs(plays: List<Play>) = group(plays.filter { it.counted }, { listOf(it.title) }, { it.artist }, { "|" + it.artist.lowercase() })
        .sortedWith(compareByDescending<Top> { it.plays }.thenByDescending { it.ms })
    fun artists(plays: List<Play>, split: (String) -> List<String>) = group(plays, { p -> split(p.artist).filter { !it.startsWith("Unknown", true) } }, { "" }, { "" }).sortedByDescending { it.ms }
    fun albums(plays: List<Play>) = group(plays, { p -> listOf(p.album).filter { it.isNotBlank() && !it.startsWith("Unknown", true) } }, { it.artist }, { "" }).sortedByDescending { it.ms }

    private fun group(plays: List<Play>, names: (Play) -> List<String>, sub: (Play) -> String, extra: (Play) -> String): List<Top> {
        val m = LinkedHashMap<String, MutableList<Pair<String, Play>>>()
        for (p in plays) for (n in names(p)) m.getOrPut(n.lowercase() + extra(p)) { mutableListOf() } += n to p
        return m.values.map { l -> l.last().let { (n, p) -> Top(n, sub(p), l.sumOf { it.second.ms }, l.count { it.second.counted }, p) } }
    }

    fun time(ms: Long): String {
        val min = ms / 60000
        return when {
            ms <= 0 -> "0 min"
            min < 1 -> "menos de 1 min"
            min < 60 -> "$min min"
            min % 60 == 0L -> "${min / 60} h"
            else -> "${min / 60} h ${min % 60} min"
        }
    }
}
