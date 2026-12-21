package com.hiresia.audioplayer.ui

import android.graphics.Color
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.bumptech.glide.Glide
import com.hiresia.audioplayer.R
import com.hiresia.audioplayer.engine.AudioPlayerController
import com.hiresia.audioplayer.engine.LiveLyricsManager
import com.hiresia.audioplayer.engine.WaveformCache
import com.hiresia.audioplayer.model.AudioTrack
import com.hiresia.audioplayer.ui.views.KaraokeLineView
import com.hiresia.audioplayer.ui.views.WaveformView

/**
 * Diapasón: letra a pantalla completa en vertical, con el aura de la portada de fondo.
 * Línea actual grande con barrido; la anterior y las dos siguientes tenues.
 */
class KaraokeActivity : AppCompatActivity() {

    companion object { const val EXTRA_ACCENT = "acento" }

    private var accent = Color.parseColor("#6DB3FF")
    private lateinit var cover: ImageView
    private lateinit var aura: View
    private lateinit var linesBox: LinearLayout
    private lateinit var tvPrev: TextView
    private lateinit var klCurrent: KaraokeLineView
    private lateinit var tvNext1: TextView
    private lateinit var tvNext2: TextView
    private lateinit var tvTitle: TextView
    private lateinit var tvArtist: TextView
    private lateinit var wave: WaveformView
    private lateinit var seek: SeekBar
    private lateinit var tvPos: TextView
    private lateinit var tvDur: TextView
    private lateinit var btnPlay: ImageButton

    private var trackId: Long? = null
    private var lyrics: List<LyricLine> = emptyList()
    private var offsetMs = 0L
    private var lineIdx = -2
    private var glow = 0f
    private var tracking = false
    private var running = false

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        accent = intent.getIntExtra(EXTRA_ACCENT, accent)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.parseColor("#111315")
        setContentView(buildUi())
    }

    private fun tv(sizeSp: Float, color: Int, bold: Boolean = true) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        gravity = Gravity.CENTER
        if (bold) typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun buildUi(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#111315")) }
        cover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.45f
            scaleX = 1.3f; scaleY = 1.3f
            if (Build.VERSION.SDK_INT >= 31) setRenderEffect(RenderEffect.createBlurEffect(dp(60f), dp(60f), Shader.TileMode.CLAMP))
        }
        root.addView(cover, FrameLayout.LayoutParams(-1, -1))
        aura = View(this).apply {
            background = GradientDrawable().apply {
                gradientType = GradientDrawable.RADIAL_GRADIENT
                colors = intArrayOf(androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 150),
                    androidx.core.graphics.ColorUtils.setAlphaComponent(accent, 40), Color.TRANSPARENT)
                setGradientCenter(0.5f, 0.42f)
                gradientRadius = resources.displayMetrics.heightPixels * 0.55f
            }
            alpha = 0.6f
        }
        root.addView(aura, FrameLayout.LayoutParams(-1, -1))
        // Oscurecer la parte de abajo para los controles
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#E6111315")))
        }, FrameLayout.LayoutParams(-1, dp(360f).toInt(), Gravity.BOTTOM))

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(col, FrameLayout.LayoutParams(-1, -1))

        // Barra superior
        val top = FrameLayout(this).apply { setPadding(dp(12f).toInt(), dp(36f).toInt(), dp(12f).toInt(), 0) }
        top.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_chevron_down)
            setColorFilter(Color.WHITE)
            background = null
            contentDescription = "Cerrar"
            setOnClickListener { finish() }
        }, FrameLayout.LayoutParams(dp(48f).toInt(), dp(48f).toInt(), Gravity.START or Gravity.CENTER_VERTICAL))
        top.addView(tv(12f, Color.parseColor("#C8D7EB")).apply { text = "KARAOKE"; letterSpacing = 0.12f },
            FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        col.addView(top, LinearLayout.LayoutParams(-1, -2))

        // Letra
        linesBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24f).toInt(), 0, dp(24f).toInt(), 0)
        }
        tvPrev = tv(18f, Color.parseColor("#8CFFFFFF"))
        klCurrent = KaraokeLineView(this).apply {
            setTextSizeSp(30f)
            highlightColor = accent
            dimColor = Color.parseColor("#80FFFFFF")
        }
        tvNext1 = tv(19f, Color.parseColor("#B3FFFFFF"))
        tvNext2 = tv(18f, Color.parseColor("#66FFFFFF"))
        val gap = dp(22f).toInt()
        linesBox.addView(tvPrev, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap })
        linesBox.addView(klCurrent, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap })
        linesBox.addView(tvNext1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f).toInt() })
        linesBox.addView(tvNext2, LinearLayout.LayoutParams(-1, -2))
        col.addView(linesBox, LinearLayout.LayoutParams(-1, 0, 1f))

        // Controles
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24f).toInt(), 0, dp(24f).toInt(), dp(28f).toInt())
        }
        tvTitle = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        tvArtist = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); setTextColor(Color.parseColor("#AAB4C3"))
            isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END
        }
        bottom.addView(tvTitle); bottom.addView(tvArtist)
        val waveBox = FrameLayout(this)
        wave = WaveformView(this).apply { setPlayedColor(accent) }
        seek = SeekBar(this).apply {
            thumb = getDrawable(R.drawable.thumb_circle_white)
            thumbTintList = android.content.res.ColorStateList.valueOf(accent)
            progressDrawable = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            background = null
            splitTrack = false
            setPadding(0, 0, 0, 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    wave.setProgressFraction(if (max > 0) p.toFloat() / max else 0f)
                    if (fromUser) tvPos.text = fmt(p.toLong())
                }
                override fun onStartTrackingTouch(sb: SeekBar?) { tracking = true }
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    tracking = false
                    AudioPlayerController.seekTo(progress.toLong())
                    lineIdx = -2
                }
            })
        }
        waveBox.addView(wave, FrameLayout.LayoutParams(-1, -1))
        waveBox.addView(seek, FrameLayout.LayoutParams(-1, -1))
        bottom.addView(waveBox, LinearLayout.LayoutParams(-1, dp(30f).toInt()).apply { topMargin = dp(14f).toInt() })
        val times = FrameLayout(this)
        tvPos = TextView(this).apply { setTextColor(Color.parseColor("#AAB4C3")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f) }
        tvDur = TextView(this).apply { setTextColor(Color.parseColor("#AAB4C3")); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f) }
        times.addView(tvPos, FrameLayout.LayoutParams(-2, -2, Gravity.START))
        times.addView(tvDur, FrameLayout.LayoutParams(-2, -2, Gravity.END))
        bottom.addView(times, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f).toInt() })
        val ctr = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun small(res: Int, desc: String, onClick: () -> Unit) = ImageButton(this).apply {
            setImageResource(res); setColorFilter(accent); background = null
            contentDescription = desc; setOnClickListener { onClick() }
        }
        ctr.addView(small(R.drawable.ic_skip_prev_white, "Anterior") { AudioPlayerController.previous() },
            LinearLayout.LayoutParams(dp(56f).toInt(), dp(56f).toInt()))
        btnPlay = ImageButton(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent) }
            setColorFilter(if (androidx.core.graphics.ColorUtils.calculateLuminance(accent) > 0.45) Color.parseColor("#0B1A2B") else Color.WHITE)
            contentDescription = "Reproducir o pausar"
            setOnClickListener { AudioPlayerController.togglePlayPause() }
        }
        ctr.addView(btnPlay, LinearLayout.LayoutParams(dp(68f).toInt(), dp(68f).toInt()).apply {
            marginStart = dp(36f).toInt(); marginEnd = dp(36f).toInt()
        })
        ctr.addView(small(R.drawable.ic_skip_next_white, "Siguiente") { AudioPlayerController.next() },
            LinearLayout.LayoutParams(dp(56f).toInt(), dp(56f).toInt()))
        bottom.addView(ctr, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12f).toInt() })
        col.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        return root
    }

    override fun onResume() {
        super.onResume()
        running = true
        trackId = null
        tick()
    }

    override fun onPause() {
        super.onPause()
        running = false
    }

    private fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }

    private fun loadTrack(t: AudioTrack) {
        trackId = t.id
        lineIdx = -2
        tvTitle.text = t.title
        tvArtist.text = if (t.album.isNotBlank() && !t.album.equals("Unknown Album", true)) "${t.artist} · ${t.album}" else t.artist
        offsetMs = getSharedPreferences("letras_ajuste", MODE_PRIVATE).getLong(t.rawPath.ifEmpty { t.path }, 0L)
        Glide.with(this).load(t.albumArtUri).into(cover)
        wave.setLevels(WaveformCache.cached(this, t))
        lyrics = LiveLyricsManager.loadLyrics(this, t, true) { id, l ->
            runOnUiThread { if (id == trackId) { lyrics = l; lineIdx = -2; checkUsable() } }
        }
        checkUsable()
    }

    private fun checkUsable() {
        val ok = lyrics.isNotEmpty() && lyrics.any { it.synced }
        if (!ok && !(lyrics.size == 1 && lyrics[0].text.contains("Cargando"))) {
            tvPrev.text = ""; tvNext1.text = ""; tvNext2.text = ""
            klCurrent.setLine("Esta canción no tiene letra sincronizada")
            klCurrent.setHighlight(0f)
        }
    }

    private fun tick() {
        if (!running) return
        val st = AudioPlayerController.playbackState.value
        val t = st.currentTrack
        if (t == null) { finish(); return }
        if (t.id != trackId) loadTrack(t)

        btnPlay.setImageResource(if (st.isPlaying) R.drawable.ic_pause_black else R.drawable.ic_play_black)
        val total = st.totalDurationMs
        if (seek.max != total.toInt()) seek.max = total.toInt()
        if (!tracking) {
            seek.progress = st.currentPositionMs.toInt()
            tvPos.text = fmt(st.currentPositionMs)
        }
        tvDur.text = fmt(total)

        // Aura que late con la música
        val lvl = maxOf(st.vuLeft, st.vuRight)
        val f = if (lvl <= 0.0001f) 0f else ((20f * kotlin.math.log10(lvl) + 30f) / 30f).coerceIn(0f, 1f)
        glow = maxOf(f, glow * 0.88f)
        aura.alpha = 0.35f + 0.6f * glow
        val sc = 1f + 0.12f * glow
        aura.scaleX = sc; aura.scaleY = sc

        if (lyrics.any { it.synced }) updateLines(st.currentPositionMs + offsetMs, total)
        window.decorView.postOnAnimation { tick() }
    }

    private fun updateLines(pos: Long, total: Long) {
        val idx = lyrics.indexOfLast { it.timeMs <= pos }
        if (idx != lineIdx) {
            val forward = idx == lineIdx + 1
            lineIdx = idx
            tvPrev.text = lyrics.getOrNull(idx - 1)?.text ?: ""
            klCurrent.setLine(lyrics.getOrNull(idx.coerceAtLeast(0))?.text ?: "")
            tvNext1.text = lyrics.getOrNull(idx.coerceAtLeast(0) + 1)?.text ?: ""
            tvNext2.text = lyrics.getOrNull(idx.coerceAtLeast(0) + 2)?.text ?: ""
            if (forward) {
                linesBox.translationY = dp(36f); linesBox.alpha = 0.6f
                linesBox.animate().translationY(0f).alpha(1f).setDuration(280).start()
            }
        }
        if (idx < 0) { klCurrent.setHighlight(0f); return }
        val line = lyrics[idx]
        val next = lyrics.getOrNull(idx + 1)
        val nextT = next?.timeMs ?: if (total > 0) total else line.timeMs + 5000L
        val len = line.text.length
        val chars = if (line.words.isNotEmpty()) {
            val wIdx = line.words.indexOfLast { it.timeMs <= pos }
            if (wIdx < 0) 0f else {
                val w = line.words[wIdx]
                val wNext = line.words.getOrNull(wIdx + 1)
                val endChar = wNext?.charStart ?: len
                val endT = wNext?.timeMs ?: minOf(nextT, w.timeMs + 900L)
                val frac = if (endT > w.timeMs) ((pos - w.timeMs).toFloat() / (endT - w.timeMs)).coerceIn(0f, 1f) else 1f
                w.charStart + (endChar - w.charStart) * frac
            }
        } else {
            val span = minOf(nextT - line.timeMs, len * 95L + 700L).coerceAtLeast(400L)
            ((pos - line.timeMs).toFloat() / span).coerceIn(0f, 1f) * len
        }
        klCurrent.setHighlight(chars)
    }
}
