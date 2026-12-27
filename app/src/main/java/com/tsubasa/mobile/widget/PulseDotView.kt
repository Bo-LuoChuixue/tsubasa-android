package com.tsubasa.mobile.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/** Glowing status indicator with an optional radar pulse while connecting. */
class PulseDotView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var dotColor = Color.parseColor("#8C9AB0")
    private var phase = 0f

    private val pulse = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1700L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            invalidate()
        }
    }

    fun setState(color: Int, pulsing: Boolean) {
        dotColor = color
        if (pulsing) {
            if (!pulse.isStarted) pulse.start()
        } else {
            pulse.cancel()
            phase = 0f
        }
        invalidate()
    }

    override fun onDetachedFromWindow() {
        pulse.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) * 0.20f
        if (pulse.isStarted) {
            val rr = r + phase * r * 2.6f
            paint.color = dotColor
            paint.alpha = ((1f - phase) * 120).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, rr, paint)
        }
        // soft glow
        paint.color = dotColor
        paint.alpha = 60
        canvas.drawCircle(cx, cy, r * 1.9f, paint)
        paint.alpha = 255
        canvas.drawCircle(cx, cy, r, paint)
        paint.color = Color.WHITE
        paint.alpha = 130
        canvas.drawCircle(cx - r * 0.28f, cy - r * 0.28f, r * 0.30f, paint)
        paint.alpha = 255
    }
}
