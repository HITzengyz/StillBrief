package com.focusinbox.app

import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** A foreground display for the existing timer. Its brightness and wake flag belong to this window. */
class DimFocusDialog(base: Context, val session: Session) :
    Dialog(base, android.R.style.Theme_Material_NoActionBar_Fullscreen) {

    class Session(var roundId: Long) {
        val enteredAt = SystemClock.elapsedRealtime()
        var hidden = false
        var controlsVisible = true
        var processingSince: Long? = null
        var finished = false
    }

    private companion object {
        const val CONTROLS_MS = 5_000
        const val MAX_PROCESSING_MS = 180_000L
    }

    private val screen = LinearLayout(context)
    private val display = object : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // Reserve room for movement before laying out the captions, or the padding clips them.
            val x = MeasureSpec.getSize(widthMeasureSpec) / 8
            val y = ((MeasureSpec.getSize(heightMeasureSpec) - dp(174)) / 2).coerceAtLeast(0)
            setPadding(x, y, x, y)
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
    }
    private val progress = caption(R.id.round_progress, 14)
    private val showNotes = Settings(base).dimNotes
    private val note = caption(R.id.round_note, 16)
    private val clock = CountdownTextView(context)
    private val controls = LinearLayout(context)
    private val toggle = Button(context)
    private var lastMinute = -1L
    private val hideControls = Runnable {
        if (ValueAnimator.areAnimatorsEnabled()) {
            controls.animate().alpha(0f).translationY(dp(6).toFloat()).setDuration(160)
                .setInterpolator(UiMotion.glide)
                .withEndAction { setControls(false) }.start()
        } else setControls(false)
    }
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

    private fun caption(viewId: Int, size: Int) = TextView(context).apply {
        id = viewId
        gravity = Gravity.CENTER
        maxLines = 1
        setTextColor(0xff8c9cb2.toInt())
        UiStyle.text(this, 400)
        setAutoSizeTextTypeUniformWithConfiguration(10, size, 1, TypedValue.COMPLEX_UNIT_SP)
        visibility = View.INVISIBLE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        screen.apply {
            id = R.id.dim_screen
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.BLACK)
            contentDescription = context.getString(R.string.dim_controls)
            setOnClickListener {
                if (session.finished) dismiss() else setControls(!controls.isShown)
            }
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val safe = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(insets.stableInsetLeft, insets.stableInsetTop, insets.stableInsetRight, insets.stableInsetBottom)
                }
                insets
            }
        }
        clock.apply {
            id = R.id.dim_clock
            gravity = Gravity.CENTER
            setTextColor(0xff99c9ff.toInt())
            maxLines = 1
            UiStyle.text(this, 430, numbers = true)
            if (session.processingSince == null)
                setAutoSizeTextTypeUniformWithConfiguration(16, 84, 2, TypedValue.COMPLEX_UNIT_SP)
            else setAutoSizeTextTypeUniformWithConfiguration(12, 24, 1, TypedValue.COMPLEX_UNIT_SP)
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                if (width > 0 && !session.finished && session.processingSince == null) {
                    val line = (width - paddingLeft - paddingRight).toFloat()
                    paint.shader = LinearGradient(line * .12f, 0f, line * .88f, 0f,
                        intArrayOf(0xff6edcff.toInt(), 0xff50aeff.toInt(), 0xff7d98ff.toInt()),
                        null, Shader.TileMode.CLAMP)
                }
            }
        }
        display.apply {
            orientation = LinearLayout.VERTICAL
            addView(progress, LinearLayout.LayoutParams(-1, dp(30)))
            addView(clock, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(note, LinearLayout.LayoutParams(-1, dp(30)))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                positionClock(animate = false)
            }
        }
        screen.addView(display, LinearLayout.LayoutParams(-1, 0, 1f))
        controls.apply {
            id = R.id.dim_controls
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(24))
            addView(TextView(context).apply {
                setText(R.string.dim_hint)
                setTextColor(0xff8c9cb2.toInt())
                textSize = 13f
                gravity = Gravity.CENTER
                UiStyle.text(this)
                setPadding(0, 0, 0, dp(16))
            }, LinearLayout.LayoutParams(-1, -2))
        }
        val actions = LinearLayout(context)
        controls.addView(actions, LinearLayout.LayoutParams(-1, -2))
        toggle.id = R.id.dim_toggle_clock
        toggle.setOnClickListener {
            session.hidden = !session.hidden
            setControls(false)
        }
        val exit = Button(context).apply {
            id = R.id.dim_exit
            setText(R.string.dim_exit)
            setOnClickListener { dismiss() }
        }
        for (button in listOf(toggle, exit)) {
            button.isAllCaps = false
            button.textSize = 15f
            button.minimumHeight = dp(52)
            button.setPadding(dp(8), dp(10), dp(8), dp(10))
            button.setTextColor(if (button === toggle) 0xffa6d6ff.toInt() else 0xffbdc8d8.toInt())
            UiStyle.text(button, 500)
            UiMotion.press(button)
            val shape = GradientDrawable().apply {
                setColor(if (button === toggle) 0xff0b2547.toInt() else 0xff141a24.toInt())
                cornerRadius = dp(26).toFloat()
            }
            button.background = RippleDrawable(ColorStateList.valueOf(0x2264aaff), shape, null)
            actions.addView(button, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (button === exit) marginStart = dp(12)
            })
        }
        screen.addView(controls, LinearLayout.LayoutParams(-1, -2))
        setContentView(screen)
        window!!.apply {
            setBackgroundDrawable(ColorDrawable(Color.BLACK))
            setLayout(-1, -1)
            if (Build.VERSION.SDK_INT in 30..34) setDecorFitsSystemWindows(false)
        }
        if (session.finished) finishDisplay() else setControls(session.controlsVisible)
    }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        if (Build.VERSION.SDK_INT >= 30) {
            window!!.insetsController?.apply {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.systemBars())
            }
        } else {
            window!!.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun setControls(visible: Boolean) {
        screen.removeCallbacks(hideControls)
        controls.animate().cancel()
        session.controlsVisible = visible
        // Keep the controls' measured space so showing them never resizes the digits.
        controls.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        display.visibility = if (visible || !session.hidden) View.VISIBLE else View.INVISIBLE
        if (!visible && session.hidden) clock.settle()
        window!!.attributes = window!!.attributes.apply {
            screenBrightness = when {
                visible -> 0.12f
                session.hidden -> 0f
                else -> 0.035f
            }
        }
        if (visible) {
            val animate = ValueAnimator.areAnimatorsEnabled()
            controls.alpha = if (animate) 0f else 1f
            controls.translationY = if (animate) dp(9).toFloat() else 0f
            if (animate) controls.animate().alpha(1f).translationY(0f).setDuration(220)
                .setInterpolator(UiMotion.ease).start()
            toggle.setText(if (session.hidden) R.string.dim_show_clock else R.string.dim_hide_clock)
            val timeout = if (Build.VERSION.SDK_INT >= 29) {
                context.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(
                    CONTROLS_MS, AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT
                )
            } else CONTROLS_MS
            screen.postDelayed(hideControls, timeout.toLong())
        }
        positionClock(animate = clock.isShown && !session.hidden)
    }

    private fun positionClock(animate: Boolean) {
        val minute = if (session.controlsVisible) -1L else (SystemClock.elapsedRealtime() - session.enteredAt) / 60_000L
        if (animate && minute == lastMinute) return
        lastMinute = minute
        // Start centered. Coprime cycles spread the digits across 323 positions before repeating.
        fun offset(steps: Int, stride: Int): Float {
            val center = steps / 2
            return (center - (minute.coerceAtLeast(0L) * stride + center) % steps) / center.toFloat()
        }
        val x = display.paddingLeft * offset(19, 7)
        val y = minOf(display.paddingTop, display.height / 4) * offset(17, 8) + if (session.controlsVisible) 0f else controls.measuredHeight / 2f
        display.animate().cancel()
        if (animate && clock.isShown && clock.hasWindowFocus() && ValueAnimator.areAnimatorsEnabled()) {
            display.animate().translationX(x).translationY(y).setDuration(if (minute > 0) 880L else 360L)
                .setInterpolator(UiMotion.ease).start()
        } else {
            display.translationX = x
            display.translationY = y
        }
    }

    fun render(timer: Store.Timer, db: Store) {
        if (session.finished) return
        if (timer.state == "PAUSED") {
            dismiss()
            return
        }
        val text = if (timer.state == "RUNNING") {
            session.roundId = timer.roundId
            progress.visibility = if (timer.mode == FocusMode.LOOP) View.VISIBLE else View.INVISIBLE
            if (progress.visibility == View.VISIBLE && progress.tag != timer.completedRounds) {
                progress.text = timer.roundProgress(context.resources)
                progress.tag = timer.completedRounds
            }
            note.visibility = if(showNotes) View.VISIBLE else View.GONE
            if(showNotes) RoundNotes.bind(note, timer)
            WidgetState.time(timer.end - System.currentTimeMillis())
        } else {
            // A single timer can finish before WorkManager sends its summary. Only hold for this round.
            val now = SystemClock.elapsedRealtime()
            val since = session.processingSince ?: now.also {
                session.processingSince = it
                progress.visibility = View.INVISIBLE
                note.visibility = View.INVISIBLE
                clock.paint.shader = null
                clock.settle()
                clock.setAutoSizeTextTypeUniformWithConfiguration(12, 24, 1, TypedValue.COMPLEX_UNIT_SP)
            }
            if (now - since >= MAX_PROCESSING_MS || !db.hasPendingSummary(session.roundId)) {
                finishDisplay()
                return
            }
            context.getString(R.string.dim_processing)
        }
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (window!!.attributes.flags and flag == 0) window!!.addFlags(flag)
        if (clock.text != text) clock.setCountdown(text, animate = clock.isShown)
        positionClock(animate = true)
    }

    private fun finishDisplay() {
        session.finished = true
        releaseScreen()
        setControls(false)
        clock.paint.shader = null
        clock.settle()
        screen.contentDescription = context.getString(R.string.dim_return)
        clock.setAutoSizeTextTypeUniformWithConfiguration(12, 24, 1, TypedValue.COMPLEX_UNIT_SP)
        clock.setText(R.string.dim_finished)
        display.postDelayed({ display.visibility = View.INVISIBLE }, CONTROLS_MS.toLong())
    }

    fun releaseScreen() {
        window!!.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStop() {
        screen.removeCallbacks(hideControls)
        controls.animate().cancel()
        display.animate().cancel()
        clock.settle()
        releaseScreen()
        super.onStop()
    }
}
