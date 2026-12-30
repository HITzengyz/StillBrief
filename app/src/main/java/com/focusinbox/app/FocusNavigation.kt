package com.focusinbox.app

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.roundToInt

/** Keep the native buttons stationary and move one glass lens behind them. */
class FocusNavigation(context: Context) : LinearLayout(context) {
    var onTab: ((Int) -> Unit)? = null
    private val palette = Palette(context)
    private val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val density = resources.displayMetrics.density
    private val surface = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lens = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val reflection = Matrix()
    private val activeInk = if (night) 0xffa1d9ff.toInt() else 0xff0754bc.toInt()
    private val inactiveInk = if (night) 0xffc0cfe6.toInt() else 0xff42536c.toInt()
    private val selectedTint = PorterDuffColorFilter(activeInk, PorterDuff.Mode.SRC_IN)
    private val tabIcons = listOf("calendar","focus","notifications","settings").map { UiSymbols.drawable(context,it,inactiveInk,23) }
    private val opaqueBase = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = palette.surface }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val frame = RectF()
    private val bubble = RectF()
    private var current = -1
    private var lit = -1
    private var position = 0f
    private var stretch = 0f
    private var glide: ValueAnimator? = null
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    private fun dp(value: Int) = (value * density).roundToInt()

    init {
        id = R.id.page_navigation
        gravity = Gravity.CENTER
        setPadding(dp(5), dp(5), dp(5), dp(5))
        setWillNotDraw(false)
        elevation = dp(6).toFloat()
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, width, height, height / 2f)
                outline.alpha = if (night) 0.65f else 0.32f
            }
        }
        if (Build.VERSION.SDK_INT >= 28) {
            outlineAmbientShadowColor = 0xff274976.toInt()
            outlineSpotShadowColor = 0xff183b6d.toInt()
        }
        listOf(R.string.nav_today, R.string.nav_focus, R.string.nav_notices, R.string.nav_settings).forEachIndexed { index, title ->
            val tab = Button(context).apply {
                setText(title)
                isAllCaps = false
                textSize = 12f
                setCompoundDrawables(null, tabIcons[index], null, null)
                compoundDrawablePadding = dp(2)
                minimumHeight = dp(54)
                minWidth = 0
                UiStyle.text(this, 500)
                background = null
                setPadding(dp(2), dp(5), dp(2), dp(4))
                UiMotion.press(this, 0.94f)
                setOnClickListener { onTab?.invoke(index+TODAY_PAGE) }
            }
            addView(tab, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec).coerceAtMost(dp(480))
        super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val edge = density / 2
        frame.set(edge, edge, w - edge, h - edge)
        fun wash(vararg colors: Long) = LinearGradient(0f, 0f, 0f, h.toFloat(),
            IntArray(colors.size) { colors[it].toInt() }, null, Shader.TileMode.CLAMP)
        surface.shader = if (night) wash(0xd224344c, 0xaa172235, 0xc1121d30)
            else wash(0xeaffffff, 0xa8fbfdff, 0xd3eef5ff)
        rim.shader = if (night) wash(0x74daedff, 0x225982ad, 0x44475a77)
            else wash(0xffffffff, 0xb2ffffff, 0x6cbbcee7)
        lens.shader = if (night) wash(0xc93a749b, 0xb7204779, 0xd11d385f)
            else wash(0xc3ace9ff, 0xabc1e3ff, 0xd4bdd8ff)
        shine.shader = LinearGradient(0f, 0f, h * 0.9f, h * 0.36f,
            intArrayOf(0x00ffffff, 0x62ffffff, 0x00ffffff), null, Shader.TileMode.CLAMP)
        invalidateOutline()
    }

    fun select(index: Int, animate: Boolean) {
        if (index == current) return
        current = index
        for (i in tabIcons.indices) getChildAt(i).isSelected = i == current
        moveToCurrent(animate)
    }

    private fun light(index: Int) {
        if (lit == index) return
        lit = index
        tabIcons.forEachIndexed { i, icon ->
            val button = getChildAt(i) as Button
            val color = if (i == index) activeInk else inactiveInk
            button.setTextColor(color)
            icon.colorFilter = if (i == index) selectedTint else null
        }
    }

    private fun moveToCurrent(animate: Boolean) {
        light(current)
        glide?.cancel()
        if (!animate || !isLaidOut || !ValueAnimator.areAnimatorsEnabled()) {
            settle()
            return
        }
        val from = position
        val distance = current - from
        val initial = stretch
        glide = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (abs(distance) > 1f) 320L else 260L
            interpolator = UiMotion.glide
            addUpdateListener {
                val t = it.animatedValue as Float
                position = from + distance * t
                stretch = initial * (1f - t) + 4f * t * (1f - t) * abs(distance).coerceAtMost(1f)
                invalidate()
            }
            start()
        }
    }

    private fun center(i: Int) = getChildAt(i).let { (it.left + it.right) / 2f }
    private fun indexAt(x: Float) = ((x - center(0)) / (center(1) - center(0))).coerceIn(0f, tabIcons.lastIndex.toFloat())

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1 && abs(event.x - downX) > slop &&
                abs(event.x - downX) > abs(event.y - downY)) {
                glide?.cancel()
                dragging = true
                follow(event.x)
                return true
            }
        }
        return false
    }

    private fun follow(x: Float) {
        position = indexAt(x)
        light(position.roundToInt())
        stretch = 0.42f
        invalidate()
    }

    // Only horizontal drags are intercepted. The native tab buttons own accessibility and performClick.
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!dragging) return super.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> follow(event.x)
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP -> {
                dragging = false
                val target = indexAt(event.x).roundToInt()
                if (event.actionMasked == MotionEvent.ACTION_UP && target != current &&
                    event.x in -slop.toFloat()..(width + slop).toFloat() && event.y in -slop.toFloat()..(height + slop).toFloat()) {
                    getChildAt(target).performClick()
                } else moveToCurrent(true)
            }
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = frame.height() / 2f
        if (Build.VERSION.SDK_INT < 31 || !canvas.isHardwareAccelerated) {
            canvas.drawRoundRect(frame, radius, radius, opaqueBase)
        }
        canvas.drawRoundRect(frame, radius, radius, surface)
        rim.alpha = 255
        canvas.drawRoundRect(frame, radius, radius, rim)
        if (current < 0) return
        val step = center(1) - center(0)
        val x = center(0) + position * step
        val half = abs(step) * (0.5f + stretch * 0.11f)
        val inset = paddingTop + stretch * density * 1.65f
        bubble.set((x - half).coerceAtLeast(density * 2), inset,
            (x + half).coerceAtMost(width - density * 2), height - inset)
        val r = bubble.height() / 2
        canvas.drawRoundRect(bubble, r, r, lens)
        // A narrow highlight travels across the curved face as it stretches and relaxes.
        reflection.setTranslate(bubble.left + bubble.width() * (0.06f + 0.37f * stretch), 0f)
        shine.shader.setLocalMatrix(reflection)
        shine.alpha = ((if (night) 48 else 114) + 96 * stretch).toInt()
        canvas.drawRoundRect(bubble, r, r, shine)
        rim.alpha = 215
        canvas.drawRoundRect(bubble, r, r, rim)
    }

    fun settle() {
        glide?.cancel()
        glide = null
        dragging = false
        if (current >= 0) light(current)
        position = current.toFloat()
        stretch = 0f
        invalidate()
    }

    override fun onDetachedFromWindow() { settle(); super.onDetachedFromWindow() }
}
