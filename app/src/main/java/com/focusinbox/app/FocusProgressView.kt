package com.focusinbox.app

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** A single light pass responds to a timer action. Only the durable timer owns the arc length. */
class FocusProgressView(context: Context) : View(context) {
    var progress = 1f
        set(value) {
            val next = value.coerceIn(0f, 1f)
            if (field != next) { field = next; invalidate() }
        }
    private val palette = Palette(context)
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val arc = RectF()
    private val matrix = Matrix()
    private var light: LinearGradient? = null
    private var pulse: ValueAnimator? = null
    private var phase = 1f

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val x = w / 2f
        val y = h / 2f
        val r = (min(w, h) / 2f - 16f * density).coerceAtLeast(1f)
        arc.set(x - r, y - r, x + r, y + r)
        light = skyGradient(context, arc)
    }

    fun respond() {
        settle()
        if (!isLaidOut || !isShown || !ValueAnimator.areAnimatorsEnabled()) return
        pulse = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460
            interpolator = UiMotion.glide
            addUpdateListener { phase = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun settle() {
        pulse?.cancel()
        pulse = null
        phase = 1f
        invalidate()
    }

    override fun onDetachedFromWindow() { settle(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val x = arc.centerX()
        val y = arc.centerY()
        val radius = arc.width() / 2f
        val pulseSize = sin(phase * Math.PI).toFloat()
        paint.style = Paint.Style.STROKE
        paint.color = palette.track
        paint.strokeWidth = (7.5f + 1.5f * pulseSize) * density
        canvas.drawCircle(x, y, radius, paint)
        if (progress > 0f) {
            matrix.setRotate(40f * pulseSize, x, y)
            light?.setLocalMatrix(matrix)
            paint.shader = light
            canvas.drawArc(arc, -90f, 360f * progress, false, paint)
            val angle = Math.toRadians((-90f + 360f * progress).toDouble())
            val px = x + cos(angle).toFloat() * radius
            val py = y + sin(angle).toFloat() * radius
            paint.style = Paint.Style.FILL
            if (pulseSize > 0f) {
                paint.alpha = (36 * pulseSize).toInt()
                canvas.drawCircle(px, py, (10f + 5f * pulseSize) * density, paint)
                paint.alpha = 255
            }
            canvas.drawCircle(px, py, (9f + pulseSize) * density, paint)
            paint.shader = null
            paint.color = palette.surface
            canvas.drawCircle(px, py, 4f * density, paint)
        }
        // Minute marks stay outside the text and never rotate with the light.
        paint.color = palette.tick
        val save = canvas.save()
        repeat(60) { index ->
            val major = index % 5 == 0
            paint.strokeWidth = if (major) 1.75f * density else density
            val top = arc.top + density * 13
            canvas.drawLine(x, top, x, top + density * (if (major) 6 else 2), paint)
            canvas.rotate(6f, x, y)
        }
        canvas.restoreToCount(save)
    }
}

/** Shared direction and colors for the two dials, with a brighter stroke on dark surfaces. */
internal fun skyGradient(context: Context, bounds: RectF): LinearGradient {
    val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val ink = if (night) intArrayOf(0xff69e5ff.toInt(), 0xff439bff.toInt(), 0xff7286ff.toInt())
        else intArrayOf(0xff00c6f5.toInt(), 0xff1589ff.toInt(), 0xff395aee.toInt())
    return LinearGradient(bounds.left, bounds.top + bounds.height() * 0.15f,
        bounds.right, bounds.bottom - bounds.height() * 0.15f, ink, null, Shader.TileMode.CLAMP)
}
