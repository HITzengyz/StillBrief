package com.focusinbox.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import kotlin.math.abs

/** The indicator moves between real tab centers, including when a tap interrupts another tap. */
class FocusNavigation(context: Context) : LinearLayout(context) {
    var onTab: ((Int) -> Unit)? = null
    private val palette = Palette(context)
    private val density = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = palette.accent
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 3f * density
    }
    private val icons = listOf("focus", "notifications", "settings")
    private var current = -1
    private var position = 0f
    private var glide: ValueAnimator? = null

    private fun dp(value: Int) = (value * density).toInt()

    init {
        id = R.id.page_navigation
        gravity = Gravity.CENTER
        setPadding(dp(10), 0, dp(10), dp(3))
        setBackgroundColor(palette.surface)
        listOf(R.string.nav_focus, R.string.nav_notices, R.string.nav_settings).forEachIndexed { index, title ->
            val tab = Button(context).apply {
                setText(title)
                isAllCaps = false
                textSize = 12f
                compoundDrawablePadding = dp(3)
                minimumHeight = dp(62)
                UiStyle.text(this, 500)
                stateListAnimator = null
                background = null
                setPadding(dp(2), dp(13), dp(2), dp(6))
                setOnClickListener { onTab?.invoke(index) }
            }
            addView(tab, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    fun select(index: Int, animate: Boolean) {
        if (index == current) return
        glide?.cancel()
        current = index
        icons.forEachIndexed { i, icon ->
            val button = getChildAt(i) as Button
            button.isSelected = i == current
            val color = if (button.isSelected) palette.accent else palette.secondary
            button.setTextColor(color)
            button.setCompoundDrawables(null, UiSymbols.drawable(context, icon, color, 23), null, null)
        }
        if (!animate || !isLaidOut || !ValueAnimator.areAnimatorsEnabled()) {
            settle()
            return
        }
        glide = ValueAnimator.ofFloat(position, index.toFloat()).apply {
            duration = 280
            interpolator = UiMotion.ease
            addUpdateListener { position = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (current < 0) return
        fun center(i: Int) = getChildAt(i).let { (it.left + it.right) / 2f }
        val start = center(0)
        val x = start + position * (center(1) - start)
        val half = (10 + 6 * abs(position - current).coerceAtMost(1f)) * density
        canvas.drawLine(x - half, line.strokeWidth / 2, x + half, line.strokeWidth / 2, line)
    }

    fun settle() {
        glide?.cancel()
        glide = null
        position = current.toFloat()
        invalidate()
    }

    override fun onDetachedFromWindow() { settle(); super.onDetachedFromWindow() }
}
