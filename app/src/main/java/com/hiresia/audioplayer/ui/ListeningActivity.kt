package com.hiresia.audioplayer.ui

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.graphics.ColorUtils
import androidx.lifecycle.lifecycleScope
import com.bumptech.glide.Glide
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.hiresia.audioplayer.R
import com.hiresia.audioplayer.model.AudioTrack
import com.hiresia.audioplayer.repository.AudioSettingsRepository
import com.hiresia.audioplayer.repository.ListeningStats
import com.hiresia.audioplayer.repository.ListeningStats.Span
import com.hiresia.audioplayer.repository.MediaRepository
import com.hiresia.audioplayer.repository.PlayHistory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/** Diapasón: "Tu música", lo que se ha escuchado por semana, mes, año o en total. */
class ListeningActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_KIND = "tipo" // "artist" o "album"
        const val EXTRA_NAME = "nombre"
        private const val MAX = 10
    }

    private val scheme by lazy { AudioSettingsRepository.getCurrentScheme() }
    private val zone get() = ZoneId.systemDefault()
    private var span = Span.WEEK
    private var back = 0
    private var job: Job? = null
    private var library: Map<String, AudioTrack>? = null
    private var byName: Map<String, AudioTrack> = emptyMap()

    private lateinit var tabs: List<Pair<Span, TextView>>
    private lateinit var btnPrev: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var tvPeriod: TextView
    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun round(color: Int, r: Int) = GradientDrawable().apply { cornerRadius = dp(r).toFloat(); setColor(color) }

    private fun label(text: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }

    private fun one(t: TextView) = t.apply { isSingleLine = true; ellipsize = TextUtils.TruncateAt.END }

    private fun icon(res: Int, desc: String, rot: Float, onClick: (View) -> Unit) = ImageButton(this).apply {
        setImageResource(res); rotation = rot; setColorFilter(scheme.text); background = null
        contentDescription = desc; setOnClickListener(onClick)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedInstanceState?.let { span = Span.values()[it.getInt("span")]; back = it.getInt("back") }
        window.statusBarColor = scheme.page
        window.navigationBarColor = scheme.page
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(scheme.page); fitsSystemWindows = true }

        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(8), 0) }
        top.addView(icon(R.drawable.ic_chevron_right, "Volver", 180f) { finish() }, LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(label("Tu música", 22f, scheme.text, true), LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(icon(R.drawable.ic_more_vert, "Más opciones", 0f) { menu(it) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        root.addView(top)

        val seg = LinearLayout(this).apply { background = round(scheme.surface, 22); setPadding(dp(4), dp(4), dp(4), dp(4)) }
        tabs = listOf(Span.WEEK to "Semana", Span.MONTH to "Mes", Span.YEAR to "Año", Span.ALL to "Todo").map { (s, name) ->
            s to label(name, 14f, scheme.text).apply {
                gravity = Gravity.CENTER
                setOnClickListener { if (span != s) { span = s; back = 0; reload() } }
                seg.addView(this, LinearLayout.LayoutParams(0, dp(38), 1f))
            }
        }
        root.addView(seg, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(8), dp(16), 0) })

        val nav = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), 0, dp(8), 0) }
        btnPrev = icon(R.drawable.ic_chevron_right, "Periodo anterior", 180f) { back++; reload() }
        btnNext = icon(R.drawable.ic_chevron_right, "Periodo siguiente", 0f) { back--; reload() }
        tvPeriod = label("", 15f, scheme.text).apply { gravity = Gravity.CENTER }
        nav.addView(btnPrev, LinearLayout.LayoutParams(dp(48), dp(44)))
        nav.addView(tvPeriod, LinearLayout.LayoutParams(0, -2, 1f))
        nav.addView(btnNext, LinearLayout.LayoutParams(dp(48), dp(44)))
        root.addView(nav)

        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(28)) }
        scroll = ScrollView(this).apply { addView(content) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        reload()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putInt("span", span.ordinal); out.putInt("back", back)
    }

    private fun menu(anchor: View) {
        android.widget.PopupMenu(this, anchor).apply {
            menu.add("Borrar historial")
            setOnMenuItemClickListener { confirmClear(); true }
            show()
        }
    }

    private fun confirmClear() {
        MaterialAlertDialogBuilder(this)
            .setTitle("¿Borrar el historial?")
            .setMessage("Se borra todo lo que muestra esta pantalla y no se puede deshacer. Tu música, tus favoritas y \"Más escuchadas\" no cambian.")
            .setPositiveButton("Borrar") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { PlayHistory.clear(this@ListeningActivity) }
                    back = 0
                    Toast.makeText(this@ListeningActivity, "Historial borrado", Toast.LENGTH_SHORT).show()
                    reload()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /* ---------------- Datos ---------------- */

    private class Data(
        val first: LocalDate, val today: LocalDate, val range: ListeningStats.Range, val plays: List<ListeningStats.Play>,
        val bars: List<ListeningStats.Bar>, val previousMs: Long?, val artists: List<ListeningStats.Top>,
        val songs: List<ListeningStats.Top>, val albums: List<ListeningStats.Top>
    )

    /** La canción como está hoy en la biblioteca: así valen las correcciones hechas después de escucharla. */
    private fun track(p: ListeningStats.Play): AudioTrack? = library?.get(p.path) ?: byName[(p.title + "|" + p.artist).lowercase()]

    private fun compute(span: Span, back: Int): Data? {
        if (library == null) {
            val all = MediaRepository.quickTracks(this)
            byName = all.associateBy { (it.title + "|" + it.artist).lowercase() }
            library = all.associateBy { PlayHistory.key(it) }
        }
        val z = zone
        val first = ListeningStats.day(PlayHistory.first(this) ?: return null, z)
        val today = LocalDate.now(z)
        val r = ListeningStats.range(span, back, today, first)
        val plays = PlayHistory.load(this, r.millis(z)).map { p ->
            val t = track(p) ?: return@map p
            ListeningStats.Play(p.start, p.path, t.title, t.artist, t.album, p.ms, p.counted)
        }
        val prev = ListeningStats.previous(span, back, today, first, System.currentTimeMillis(), z)?.let { PlayHistory.totalMs(this, it) }
        return Data(first, today, r, plays, ListeningStats.bars(span, r, plays, z), prev,
            ListeningStats.artists(plays) { MediaRepository.splitArtists(it) }.take(MAX),
            ListeningStats.songs(plays).take(MAX), ListeningStats.albums(plays).take(MAX))
    }

    private fun reload() {
        for ((s, tv) in tabs) {
            val on = s == span
            tv.background = if (on) round(scheme.accent, 18) else null
            tv.setTextColor(if (on) scheme.onAccent else scheme.text)
        }
        job?.cancel()
        val s = span; val b = back
        job = lifecycleScope.launch {
            val d = withContext(Dispatchers.IO) { compute(s, b) }
            show(d)
        }
    }

    /* ---------------- Pantalla ---------------- */

    private fun enable(b: ImageButton, on: Boolean) { b.isEnabled = on; b.alpha = if (on) 1f else 0.25f }

    private fun show(d: Data?) {
        content.removeAllViews()
        scroll.scrollTo(0, 0)
        enable(btnNext, back > 0)
        enable(btnPrev, d != null && span != Span.ALL && d.range.from > d.first)
        if (d == null) {
            tvPeriod.text = ""
            empty("Aún no hay nada que mostrar.\n\nDiapasón empieza a anotar lo que escuchas a partir de esta versión. Pon música y vuelve en un rato.")
            return
        }
        tvPeriod.text = ListeningStats.label(span, d.range)
        if (d.plays.isEmpty()) { empty("No escuchaste música en este periodo."); return }

        val total = d.plays.sumOf { it.ms }
        val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = round(scheme.surface, 18); setPadding(dp(17), dp(15), dp(17), dp(13)) }
        card.addView(label(if (back == 0 && span != Span.ALL) "Llevas" else "Escuchaste", 13f, scheme.muted))
        card.addView(label(ListeningStats.time(total), 34f, scheme.text, true))
        d.previousMs?.let { prev -> compareText(total, prev)?.let { card.addView(label(it, 13f, scheme.muted)) } }
        card.addView(Bars(this, d.bars), LinearLayout.LayoutParams(-1, dp(136)).apply { topMargin = dp(12) })
        content.addView(card)

        val counted = d.plays.count { it.counted }
        val songs = d.plays.filter { it.counted }.map { (it.title + "|" + it.artist).lowercase() }.distinct().size
        val (active, days) = ListeningStats.activeDays(d.range, d.plays, zone, d.today, d.first)
        val row = LinearLayout(this)
        listOf("$counted" to (if (counted == 1) "reproducción" else "reproducciones"), "$songs" to (if (songs == 1) "canción" else "canciones"),
            "$active de $days" to (if (days == 1) "día con música" else "días con música")).forEachIndexed { i, (a, b) ->
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; background = round(scheme.surface, 14); setPadding(dp(6), dp(11), dp(6), dp(11)) }
            c.addView(one(label(a, 18f, scheme.text, true)).apply { gravity = Gravity.CENTER })
            c.addView(one(label(b, 11.5f, scheme.muted)).apply { gravity = Gravity.CENTER })
            row.addView(c, LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(10) })
        }
        content.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        if (d.artists.isNotEmpty()) {
            section("Artistas")
            strip(d.artists, 84, true) { top, img ->
                ArtistPhotoBinder.bind(img, top.name, track(top.sample)?.albumArtUri, AudioSettingsRepository.getDefaultCoverResId(), circle = true)
            }
        }
        if (d.songs.isNotEmpty()) {
            section("Canciones")
            d.songs.forEachIndexed { i, t -> songRow(i + 1, t) }
        }
        if (d.albums.isNotEmpty()) {
            section("Álbumes")
            strip(d.albums, 116, false) { top, img -> cover(img, top) }
        }
    }

    private fun empty(msg: String) {
        content.addView(label(msg, 15f, scheme.muted).apply { gravity = Gravity.CENTER; setPadding(dp(20), dp(80), dp(20), 0) })
    }

    private fun compareText(now: Long, prev: Long): CharSequence? {
        val what = when (span) { Span.WEEK -> "la semana anterior"; Span.MONTH -> "el mes anterior"; else -> "el año anterior" } +
            if (back == 0) " a estas alturas" else ""
        val diff = now - prev
        if (Math.abs(diff) < 60_000) return "Igual que $what"
        val head = (if (diff > 0) "↑ " else "↓ ") + ListeningStats.time(Math.abs(diff))
        return SpannableStringBuilder(head + (if (diff > 0) " más que " else " menos que ") + what).apply {
            setSpan(ForegroundColorSpan(if (diff > 0) scheme.accent else scheme.text), 0, head.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun section(name: String) = content.addView(label(name, 18f, scheme.text, true).apply { setPadding(0, dp(22), 0, dp(10)) })

    private fun cover(img: ImageView, t: ListeningStats.Top) {
        val ph = AudioSettingsRepository.getDefaultCoverResId()
        Glide.with(this).load(track(t.sample)?.albumArtUri).placeholder(ph).error(ph).centerCrop().into(img)
    }

    private fun clip(v: View, r: Int) {
        v.clipToOutline = true
        v.background = round(scheme.surface2, r)
    }

    private fun strip(list: List<ListeningStats.Top>, size: Int, artist: Boolean, bind: (ListeningStats.Top, ImageView) -> Unit) {
        val row = LinearLayout(this)
        list.forEach { t ->
            val c = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clip(this, if (artist) size / 2 else 14) }
            c.addView(img, LinearLayout.LayoutParams(dp(size), dp(size)))
            c.addView(one(label(t.name, 13f, scheme.text)).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) }, LinearLayout.LayoutParams(dp(size), -2))
            c.addView(one(label(if (t.ms < 60_000) "<1 min" else ListeningStats.time(t.ms), 12f, scheme.muted)).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(dp(size), -2))
            c.setOnClickListener { open(if (artist) "artist" else "album", t.name) }
            row.addView(c, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(14) })
            bind(t, img)
        }
        content.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(row) })
    }

    private fun songRow(n: Int, t: ListeningStats.Top) {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
        row.addView(label("$n", 14f, scheme.muted), LinearLayout.LayoutParams(dp(26), -2))
        val img = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clip(this, 9) }
        row.addView(img, LinearLayout.LayoutParams(dp(46), dp(46)))
        cover(img, t)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(one(label(t.name, 15f, scheme.text)))
        col.addView(one(label(t.sub, 13f, scheme.muted)))
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12); marginEnd = dp(10) })
        row.addView(label(if (t.plays == 1) "1 vez" else "${t.plays} veces", 13f, scheme.muted))
        row.setOnClickListener { open("album", t.sample.album) }
        content.addView(row)
    }

    private fun open(kind: String, name: String) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_KIND, kind).putExtra(EXTRA_NAME, name))
        finish()
    }

    /** Barras de tiempo; la más alta va con el color de acento. */
    private inner class Bars(ctx: Context, private val bars: List<ListeningStats.Bar>) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = scheme.muted; textAlign = Paint.Align.CENTER; textSize = 11f * resources.displayMetrics.scaledDensity }
        private val max = bars.maxOf { it.ms }.coerceAtLeast(1)
        private val soft = ColorUtils.blendARGB(scheme.surface2, scheme.accent, 0.45f)

        init {
            contentDescription = "Tiempo por periodo: " + bars.filter { it.ms > 0 }.joinToString { "${it.label} ${ListeningStats.time(it.ms)}" }
        }

        override fun onDraw(c: Canvas) {
            val n = bars.size
            val slot = width / n.toFloat()
            val gap = if (n > 15) slot * 0.25f else minOf(slot * 0.22f, dp(12).toFloat())
            val barW = minOf(slot - gap, dp(56).toFloat())
            val line = txt.textSize * 1.35f
            val top = line; val bottom = height - line - dp(4)
            bars.forEachIndexed { i, b ->
                val cx = slot * (i + 0.5f)
                val h = maxOf(dp(3).toFloat(), (bottom - top) * b.ms / max)
                p.color = if (b.ms == max) scheme.accent else if (b.ms == 0L) scheme.surface2 else soft
                val r = minOf(dp(6).toFloat(), barW / 2, h / 2)
                c.drawRoundRect(cx - barW / 2, bottom - h, cx + barW / 2, bottom, r, r, p)
                if (n <= 12 && b.ms > 0) {
                    val min = b.ms / 60000
                    val s = if (min == 0L) "<1" else if (min < 180) "$min" else "${min / 60} h"
                    c.drawText(s, cx, bottom - h - dp(4), txt)
                }
                if (b.label.isNotEmpty()) c.drawText(b.label, cx, height - dp(3).toFloat(), txt)
            }
        }
    }
}
