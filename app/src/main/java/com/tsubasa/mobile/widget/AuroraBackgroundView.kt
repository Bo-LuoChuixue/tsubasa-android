package com.tsubasa.mobile.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Animated "aurora" backdrop: a near-black base with a handful of slow,
 * drifting colour fields. Every glass surface in the app is drawn on top of
 * this view, and GlassCard re-draws the very same scene (aligned and softened)
 * inside its own bounds, which is what makes the cards read as frosted glass
 * over a live background.
 */
class AuroraBackgroundView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private data class Blob(
        val color: Int,
        val cx: Float, val cy: Float,     // base centre, fraction of width/height
        val radius: Float,                // fraction of max(width, height)
        val ax: Float, val ay: Float,     // drift amplitude
        val sx: Float, val sy: Float,     // drift speed
        val phase: Float
    )

    private val blobs = listOf(
        Blob(0xFF2F7BFF.toInt(), 0.12f, 0.08f, 0.80f, 0.10f, 0.06f, 0.9f, 0.6f, 0.0f),
        Blob(0xFF7B3FF2.toInt(), 0.92f, 0.20f, 0.74f, 0.08f, 0.08f, 0.6f, 0.8f, 1.7f),
        Blob(0xFF00B8D9.toInt(), 0.74f, 0.80f, 0.84f, 0.10f, 0.05f, 0.7f, 0.5f, 3.1f),
        Blob(0xFFE5489B.toInt(), 0.16f, 0.88f, 0.68f, 0.07f, 0.07f, 0.8f, 0.9f, 4.4f),
        Blob(0xFF12C99A.toInt(), 0.50f, 0.46f, 0.58f, 0.12f, 0.09f, 0.5f, 0.7f, 5.6f)
    )

    private var time = 0f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 32000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            time = it.animatedValue as Float
            invalidate()
        }
    }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!animator.isStarted) animator.start()
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        drawScene(canvas, 0f, 0f, false)
    }

    /**
     * Draws the scene translated by (dx, dy). soft=true is the "through glass"
     * variant: wider, dimmer fields, used by GlassCard for its backdrop.
     */
    fun drawScene(canvas: Canvas, dx: Float, dy: Float, soft: Boolean) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.save()
        canvas.translate(dx, dy)
        canvas.drawColor(0xFF05070F.toInt())
        val base = max(w, h)
        val ang = time * 2.0 * Math.PI
        for (b in blobs) {
            val x = (b.cx + b.ax * sin(ang * b.sx + b.phase)).toFloat() * w
            val y = (b.cy + b.ay * cos(ang * b.sy + b.phase * 1.3)).toFloat() * h
            val r = b.radius * base * (if (soft) 1.22f else 1f)
            val a = if (soft) 0.42f else 0.80f
            val c = b.color
            val center = Color.argb((a * 255).toInt(), Color.red(c), Color.green(c), Color.blue(c))
            val mid = Color.argb((a * 140).toInt(), Color.red(c), Color.green(c), Color.blue(c))
            val edge = Color.argb(0, Color.red(c), Color.green(c), Color.blue(c))
            paint.shader = RadialGradient(
                x, y, r, intArrayOf(center, mid, edge), floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
        }
        // gentle vignette so glass highlights read better near the edges
        paint.shader = LinearGradient(
            0f, 0f, 0f, h, intArrayOf(0x00000000, 0x59000000), floatArrayOf(0.55f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        canvas.restore()
    }
}
