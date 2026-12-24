package com.corbin.pocketagent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/** Three softly bouncing dots, shown while Rook waits for a reply. */
class TypingDotsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var color = 0xFFFFFFFF.toInt()
    private var phase = 0f
    private val tick = object : Runnable {
        override fun run() {
            phase += 0.12f
            invalidate()
            postOnAnimation(this)
        }
    }

    fun setDotColor(c: Int) {
        color = c
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        postOnAnimation(tick)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = resources.displayMetrics.density
        val r = 3.2f * d
        val gap = 13f * d
        val cy = height / 2f
        val start = width / 2f - gap
        for (i in 0..2) {
            val a = (0.35f + 0.65f * (0.5f + 0.5f * sin(phase - i * 0.9 + PI / 2))).toFloat()
            paint.color = color
            paint.alpha = (a * 255).toInt().coerceIn(0, 255)
            val cy2 = cy - 2.5f * d * (a - 0.35f)
            canvas.drawCircle(start + i * gap, cy2, r, paint)
        }
    }
}
