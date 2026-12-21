package com.hiresia.audioplayer.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.log10
import kotlin.math.max

/**
 * Diapasón: medidor de nivel I/D. Escala de -48 dBFS a 0 dBFS.
 * Verde hasta -6 dB, ámbar hasta -1 dB y rojo arriba; el cuadro rojo del final se enciende
 * cuando la señal llega a 0 dBFS (saturación digital) y se queda encendido 2 segundos.
 * Mide la señal digital antes del volumen del DAC: no indica qué tan fuerte suena en tus oídos.
 */
class VuMeterView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11 * dp
        color = Color.parseColor("#A4ACB2")
    }
    private val rect = RectF()

    var trackColor = Color.parseColor("#292E33")
    private val green = Color.parseColor("#3DDC84")
    private val amber = Color.parseColor("#F5B841")
    private val red = Color.parseColor("#FF5252")

    private var levelL = 0f
    private var levelR = 0f
    private var peakHoldL = 0f
    private var peakHoldR = 0f
    private var peakTimeL = 0L
    private var peakTimeR = 0L
    private var clipUntil = 0L

    /** Recibe picos lineales 0..1 (1 = 0 dBFS). */
    fun setLevels(left: Float, right: Float) {
        val now = SystemClock.uptimeMillis()
        val l = toFraction(left)
        val r = toFraction(right)
        // Caída suave para que se vea como un medidor real
        levelL = max(l, levelL - 0.04f)
        levelR = max(r, levelR - 0.04f)
        if (l >= peakHoldL || now - peakTimeL > 1200) { peakHoldL = l; peakTimeL = now }
        if (r >= peakHoldR || now - peakTimeR > 1200) { peakHoldR = r; peakTimeR = now }
        if (left >= 0.999f || right >= 0.999f) clipUntil = now + 2000
        invalidate()
    }

    private fun toFraction(linear: Float): Float {
        if (linear <= 0.0000039f) return 0f // < -48 dB
        val db = 20f * log10(linear.coerceAtMost(1f))
        return ((db + 48f) / 48f).coerceIn(0f, 1f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (34 * dp).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val labelW = 16 * dp
        val clipW = 14 * dp
        val gap = 6 * dp
        val barH = 9 * dp
        val left = labelW
        val right = width - clipW - gap
        val y1 = 4 * dp
        val y2 = y1 + barH + 6 * dp
        canvas.drawText("I", 2 * dp, y1 + barH - 1 * dp, textPaint)
        canvas.drawText("D", 2 * dp, y2 + barH - 1 * dp, textPaint)
        drawBar(canvas, left, right, y1, barH, levelL, peakHoldL)
        drawBar(canvas, left, right, y2, barH, levelR, peakHoldR)
        // Cuadro de saturación
        paint.color = if (SystemClock.uptimeMillis() < clipUntil) red else trackColor
        rect.set(width - clipW, y1, width.toFloat(), y2 + barH)
        canvas.drawRoundRect(rect, 3 * dp, 3 * dp, paint)
        if (SystemClock.uptimeMillis() < clipUntil) postInvalidateDelayed(250)
    }

    private fun drawBar(c: Canvas, l: Float, r: Float, y: Float, h: Float, level: Float, peak: Float) {
        val w = r - l
        paint.color = trackColor
        rect.set(l, y, r, y + h)
        c.drawRoundRect(rect, h / 2, h / 2, paint)
        if (level <= 0f) return
        // -6 dB y -1 dB en la escala de 48 dB
        val g = 42f / 48f
        val a = 47f / 48f
        fun seg(from: Float, to: Float, color: Int) {
            if (level <= from) return
            paint.color = color
            rect.set(l + w * from, y, l + w * minOf(level, to), y + h)
            c.drawRect(rect, paint)
        }
        seg(0f, g, green); seg(g, a, amber); seg(a, 1f, red)
        if (peak > 0.02f) {
            paint.color = if (peak >= a) red else if (peak >= g) amber else green
            val x = l + w * peak
            rect.set(x - 1.5f * dp, y, x + 1.5f * dp, y + h)
            c.drawRect(rect, paint)
        }
    }
}
