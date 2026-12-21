package com.hiresia.audioplayer.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * Diapasón: barra de avance con la forma de onda de la canción (líneas finas).
 * Lo escuchado va con el color de acento y lo que falta en gris. El toque y el arrastre
 * los maneja el SeekBar transparente que va encima.
 */
class WaveformView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var levels: FloatArray? = null
    private var fraction = 0f
    private val played = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; color = Color.parseColor("#6DB3FF") }
    private val rest = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; color = Color.parseColor("#66FFFFFF") }

    fun setLevels(v: FloatArray?) { levels = v; invalidate() }
    fun setProgressFraction(f: Float) {
        val c = f.coerceIn(0f, 1f)
        if (kotlin.math.abs(c - fraction) > 0.0005f) { fraction = c; invalidate() }
    }
    fun setPlayedColor(c: Int) { played.color = c; invalidate() }
    fun setRestColor(c: Int) { rest.color = c; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val data = levels
        val n = data?.size ?: BARS
        val step = w / n
        val stroke = (step * 0.45f).coerceAtLeast(1.5f)
        played.strokeWidth = stroke; rest.strokeWidth = stroke
        val cy = h / 2f
        val maxH = h - stroke
        for (i in 0 until n) {
            val l = data?.get(i) ?: 0.12f
            val bh = (l * maxH).coerceAtLeast(stroke)
            val x = i * step + step / 2f
            val p = if ((i + 0.5f) / n <= fraction) played else rest
            canvas.drawLine(x, cy - bh / 2f, x, cy + bh / 2f, p)
        }
    }

    companion object { const val BARS = 110 }
}
