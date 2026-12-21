package com.hiresia.audioplayer.ui.views

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.View

/**
 * Diapasón: una línea de letra que se "va leyendo": el color avanza sobre el texto.
 * highlightChars indica cuántos caracteres ya se cantaron (puede ser fraccionario).
 */
class KaraokeLineView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val dp = resources.displayMetrics.density
    private val paint = TextPaint(TextPaint.ANTI_ALIAS_FLAG).apply {
        textSize = 19 * resources.displayMetrics.scaledDensity
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }
    private var layout: StaticLayout? = null
    private var text: String = ""

    var dimColor: Int = Color.argb(110, 255, 255, 255)
        set(v) { field = v; invalidate() }
    var highlightColor: Int = Color.WHITE
        set(v) { field = v; invalidate() }

    private var highlightChars = 0f

    /** Diapasón: tamaño de letra (por defecto 19 sp). */
    fun setTextSizeSp(sp: Float) {
        paint.textSize = sp * resources.displayMetrics.scaledDensity
        layout = null
        requestLayout(); invalidate()
    }

    fun setLine(newText: String) {
        if (newText == text) return
        text = newText
        highlightChars = 0f
        layout = null
        requestLayout()
        invalidate()
    }

    fun setHighlight(chars: Float) {
        val c = chars.coerceIn(0f, text.length.toFloat())
        if (kotlin.math.abs(c - highlightChars) < 0.05f) return
        highlightChars = c
        invalidate()
    }

    private fun buildLayout(width: Int): StaticLayout {
        val w = width.coerceAtLeast(1)
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, w)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setMaxLines(2)
            .setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false)
            .build()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        buildLayout(w - paddingLeft - paddingRight).also { layout = it }
        // Diapasón: siempre reserva dos renglones para que la pantalla no cambie de tamaño
        val fm = paint.fontMetrics
        val twoLines = kotlin.math.ceil((fm.descent - fm.ascent) * 2).toInt()
        setMeasuredDimension(w, twoLines + paddingTop + paddingBottom)
    }

    override fun onDraw(canvas: Canvas) {
        val l = layout ?: buildLayout(width - paddingLeft - paddingRight).also { layout = it }
        canvas.save()
        val freeH = height - paddingTop - paddingBottom - l.height
        canvas.translate(paddingLeft.toFloat(), paddingTop + (freeH / 2f).coerceAtLeast(0f))
        paint.color = dimColor
        l.draw(canvas)
        if (highlightChars > 0f) {
            paint.color = highlightColor
            val full = highlightChars.toInt()
            for (line in 0 until l.lineCount) {
                val start = l.getLineStart(line)
                val end = l.getLineEnd(line)
                val top = l.getLineTop(line).toFloat()
                val bottom = l.getLineBottom(line).toFloat()
                val left = l.getLineLeft(line)
                val right = l.getLineRight(line)
                val x = when {
                    full >= end -> right
                    full < start -> continue
                    else -> {
                        val a = l.getPrimaryHorizontal(full)
                        val b = if (full + 1 <= end) l.getPrimaryHorizontal((full + 1).coerceAtMost(end)) else right
                        val bb = if (b < a) right else b
                        a + (bb - a) * (highlightChars - full)
                    }
                }
                canvas.save()
                canvas.clipRect(left, top, x, bottom)
                l.draw(canvas)
                canvas.restore()
            }
        }
        canvas.restore()
    }
}
