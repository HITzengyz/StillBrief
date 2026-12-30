package com.focusinbox.app

import android.annotation.TargetApi
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** The dock is measured first. Scroll content can pass behind it, but can always scroll clear of it. */
internal class GlassPageHost(context: Context) : FrameLayout(context) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    val bar = FocusNavigation(context)
    val actions = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), 0, dp(20), dp(4))
        visibility = View.GONE
    }
    private val dock = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
        isClickable = true
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        addView(actions, LinearLayout.LayoutParams(-1, -2))
        addView(bar, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(20), dp(8), dp(20), dp(10)) })
    }

    fun withDock(): FrameLayout = object : FrameLayout(context) {
        init {
            addView(this@GlassPageHost, LayoutParams(-1, -1))
            addView(dock, LayoutParams(-1, -2, Gravity.BOTTOM))
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // Reserve the measured height without placing the dock before the page in traversal order.
            measureChildWithMargins(dock, widthMeasureSpec, 0, heightMeasureSpec, 0)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    private val backdrop = if (Build.VERSION.SDK_INT >= 31) Backdrop(resources.displayMetrics.density) else null
    private val base = Palette(context).background
    private val fade = Paint()
    private val fadeDepth = 14f * resources.displayMetrics.density
    private var fadeTop = Int.MIN_VALUE

    fun newScroll() = object : ScrollView(context) {
        init {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
        }
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setPadding(0, 0, 0, dock.measuredHeight)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        val top = dock.top
        if (fadeTop != top) {
            fadeTop = top
            fade.shader = LinearGradient(0f, top - fadeDepth, 0f, top.toFloat(),
                base and 0xffffff, base, Shader.TileMode.CLAMP)
        }
        val hasGlass = bar.visibility==View.VISIBLE && canvas.isHardwareAccelerated && bar.width > 0 && bar.height > 0
        if (Build.VERSION.SDK_INT >= 31 && hasGlass && backdrop != null) {
            // Record only our own page, never the window, dock, or its labels.
            val page = backdrop.begin(width, height)
            super.dispatchDraw(page)
            backdrop.drawPage(canvas)
        } else {
            super.dispatchDraw(canvas)
        }
        // Hide sharp fragments in the gaps. The lens still samples the original page, before this fade.
        if(bar.visibility==View.VISIBLE) {
            canvas.drawRect(0f, top - fadeDepth, width.toFloat(), height.toFloat(), fade)
        } else {
            canvas.save()
            canvas.clipRect(0,top,width,height)
            canvas.drawColor(base)
            canvas.restore()
        }
        if (Build.VERSION.SDK_INT >= 31 && hasGlass && backdrop != null) {
            backdrop.drawGlass(canvas, dock.left + bar.left, top + bar.top, bar.width, bar.height)
        }
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= 31) backdrop?.release()
        super.onDetachedFromWindow()
    }
}

/** Reuse the page's display list. Only the bar-sized sample gets an offscreen effect. */
@TargetApi(31)
private class Backdrop(density: Float) {
    // Only blurred colors are sampled at half resolution. The page, glass rim and icons stay native.
    private val sampleDensity = density / 2
    private val page = RenderNode("StillBrief page")
    private val sample = RenderNode("StillBrief navigation backdrop").apply {
        pivotX = 0f
        pivotY = 0f
    }
    // Spread letter shapes across the glass and reflect edge pixels instead of smearing a clipped row.
    private val blur = RenderEffect.createBlurEffect(18f * sampleDensity, 15f * sampleDensity, Shader.TileMode.MIRROR)

    fun begin(width: Int, height: Int): Canvas {
        page.setPosition(0, 0, width, height)
        return page.beginRecording()
    }

    fun drawPage(canvas: Canvas) {
        page.endRecording()
        canvas.drawRenderNode(page)
    }

    fun drawGlass(canvas: Canvas, x: Int, y: Int, width: Int, height: Int) {
        val w = (width + 1) / 2
        val h = (height + 1) / 2
        sample.scaleX = width.toFloat() / w
        sample.scaleY = height.toFloat() / h
        if (sample.setPosition(x, y, x + w, y + h) || !sample.hasDisplayList()) {
            sample.setOutline(Outline().apply { setRoundRect(0, 0, w, h, h / 2f) })
            sample.clipToOutline = true
            sample.setRenderEffect(if (Build.VERSION.SDK_INT >= 33) refract(w, h) else blur)
            val crop = sample.beginRecording()
            crop.scale(1f / sample.scaleX, 1f / sample.scaleY)
            crop.translate(-x.toFloat(), -y.toFloat())
            crop.drawRenderNode(page)
            sample.endRecording()
        }
        canvas.drawRenderNode(sample)
    }

    @TargetApi(33)
    private fun refract(width: Int, height: Int): RenderEffect {
        // Signed distance from the capsule edge bends only the outer band of the blurred page.
        val lens = RuntimeShader("""
            uniform shader source;
            uniform float2 size;
            uniform float rim;
            half4 main(float2 p) {
                float r = size.y * 0.5;
                float2 axis = float2(clamp(p.x, r, size.x - r), r);
                float2 delta = p - axis;
                float d = length(delta);
                float curve = smoothstep(r - rim, r, d);
                return source.eval(p - delta * (curve * rim * 0.68 / max(d, 1.0)));
            }
        """.trimIndent())
        lens.setFloatUniform("size", width.toFloat(), height.toFloat())
        lens.setFloatUniform("rim", 14f * sampleDensity)
        return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(lens, "source"), blur)
    }

    fun release() {
        sample.discardDisplayList()
        page.discardDisplayList()
    }
}
