package com.tsubasa.mobile.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.tsubasa.mobile.R

/**
 * Liquid-glass container. Draws, inside its rounded bounds:
 *  1. the app's aurora background, aligned to where it sits behind the card
 *     and softened (the "refracted backdrop"),
 *  2. a frosted white tint plus a specular sheen along the top edge,
 *  3. a rim-light stroke that is brightest at the top-left and fades around.
 * Children are drawn on top as usual.
 */
class GlassCard @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val rect = RectF()
    private val loc = IntArray(2)
    private val bgLoc = IntArray(2)

    /** Corner radius in dp; 28 looks like a squircle-ish iOS card. */
    var cornerRadiusDp: Float = 28f
        set(value) {
            field = value
            invalidate()
        }

    init {
        setWillNotDraw(false)
        val pad = (20 * density).toInt()
        setPadding(pad, pad, pad, pad)
        val ta = context.obtainStyledAttributes(attrs, R.styleable.GlassCard)
        cornerRadiusDp = ta.getDimension(R.styleable.GlassCard_glassRadius, 28f * density) / density
        ta.recycle()
    }

    override fun dispatchDraw(canvas: Canvas) {
        drawGlass(canvas)
        super.dispatchDraw(canvas)
    }

    private fun drawGlass(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val rad = minOf(cornerRadiusDp * density, minOf(w, h) / 2f)
        rect.set(0f, 0f, w, h)
        path.reset()
        path.addRoundRect(rect, rad, rad, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(path)

        // 1. refracted backdrop
        val bg = findAurora()
        if (bg != null) {
            getLocationInWindow(loc)
            bg.getLocationInWindow(bgLoc)
            bg.drawScene(canvas, (bgLoc[0] - loc[0]).toFloat(), (bgLoc[1] - loc[1]).toFloat(), true)
        } else {
            canvas.drawColor(0xFF0A0F1E.toInt())
        }

        // 2. frosted tint, brighter toward the top-left
        paint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(0x47FFFFFF, 0x1FFFFFFF, 0x0FFFFFFF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)

        // specular sheen along the top edge
        paint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.5f, intArrayOf(0x3DFFFFFF, 0x00FFFFFF), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h * 0.5f, paint)

        // soft inner shade at the bottom for depth
        paint.shader = LinearGradient(
            0f, h * 0.55f, 0f, h, intArrayOf(0x00000000, 0x38000000), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h * 0.55f, w, h, paint)
        paint.shader = null
        canvas.restore()

        // 3. rim light
        rimPaint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(0xA6FFFFFF.toInt(), 0x33FFFFFF, 0x12FFFFFF, 0x47FFFFFF),
            floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP
        )
        rimPaint.strokeWidth = 1.2f * density
        canvas.drawPath(path, rimPaint)
        rimPaint.shader = null
    }

    private fun findAurora(): AuroraBackgroundView? {
        var p: Any? = parent
        while (p is ViewGroup) {
            for (i in 0 until p.childCount) {
                val c = p.getChildAt(i)
                if (c is AuroraBackgroundView) return c
            }
            p = p.parent
        }
        return null
    }
}
