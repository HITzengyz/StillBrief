package com.focusinbox.app

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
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
    private val clock = TextView(context)
    private val controls = LinearLayout(context)
    private val toggle = Button(context)
    private val hideControls = Runnable { setControls(false) }
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).toInt()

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
            setTextColor(0xff99b8ae.toInt())
            maxLines = 1
            UiStyle.text(this, 350, numbers = true)
            if (session.processingSince == null)
                setAutoSizeTextTypeUniformWithConfiguration(16, 84, 2, TypedValue.COMPLEX_UNIT_SP)
            else setAutoSizeTextTypeUniformWithConfiguration(12, 24, 1, TypedValue.COMPLEX_UNIT_SP)
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                // Padding bounds the maximum displacement, even on a small landscape display.
                setPadding(width / 8, height / 4, width / 8, height / 4)
                positionClock()
            }
        }
        screen.addView(clock, LinearLayout.LayoutParams(-1, 0, 1f))
        controls.apply {
            id = R.id.dim_controls
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(24))
            addView(TextView(context).apply {
                setText(R.string.dim_hint)
                setTextColor(0xff92a49f.toInt())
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
            button.stateListAnimator = null
            button.textSize = 15f
            button.minimumHeight = dp(52)
            button.setPadding(dp(8), dp(10), dp(8), dp(10))
            button.setTextColor(if (button === toggle) 0xffb1d7ca.toInt() else 0xffbdc6c3.toInt())
            UiStyle.text(button, 500)
            val shape = GradientDrawable().apply {
                setColor(if (button === toggle) 0xff152b25.toInt() else 0xff181b1a.toInt())
                cornerRadius = dp(14).toFloat()
            }
            button.background = RippleDrawable(ColorStateList.valueOf(0x2264a993), shape, null)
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
        session.controlsVisible = visible
        controls.visibility = if (visible) View.VISIBLE else View.GONE
        clock.visibility = if (visible || !session.hidden) View.VISIBLE else View.INVISIBLE
        window!!.attributes = window!!.attributes.apply {
            screenBrightness = when {
                visible -> 0.12f
                session.hidden -> 0f
                else -> 0.035f
            }
        }
        if (visible) {
            toggle.setText(if (session.hidden) R.string.dim_show_clock else R.string.dim_hide_clock)
            val timeout = if (Build.VERSION.SDK_INT >= 29) {
                context.getSystemService(AccessibilityManager::class.java).getRecommendedTimeoutMillis(
                    CONTROLS_MS, AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT
                )
            } else CONTROLS_MS
            screen.postDelayed(hideControls, timeout.toLong())
        }
        positionClock()
    }

    private fun positionClock() {
        val minute = if (session.controlsVisible) 0L else (SystemClock.elapsedRealtime() - session.enteredAt) / 60_000L
        // Start centered. Coprime cycles spread the digits across 323 positions before repeating.
        fun offset(steps: Int, stride: Int): Float {
            val center = steps / 2
            return (center - (minute * stride + center) % steps) / center.toFloat()
        }
        clock.translationX = clock.paddingLeft * offset(19, 7)
        clock.translationY = clock.paddingTop * offset(17, 8)
    }

    fun render(timer: Store.Timer, db: Store) {
        if (session.finished) return
        if (timer.state == "PAUSED") {
            dismiss()
            return
        }
        val text = if (timer.state == "RUNNING") {
            session.roundId = timer.roundId
            WidgetState.time(timer.end - System.currentTimeMillis())
        } else {
            // A single timer can finish before WorkManager sends its summary. Only hold for this round.
            val now = SystemClock.elapsedRealtime()
            val since = session.processingSince ?: now.also {
                session.processingSince = it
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
        if (clock.text != text) clock.text = text
        positionClock()
    }

    private fun finishDisplay() {
        session.finished = true
        releaseScreen()
        setControls(false)
        screen.contentDescription = context.getString(R.string.dim_return)
        clock.setAutoSizeTextTypeUniformWithConfiguration(12, 24, 1, TypedValue.COMPLEX_UNIT_SP)
        clock.setText(R.string.dim_finished)
        clock.postDelayed({ clock.visibility = View.INVISIBLE }, CONTROLS_MS.toLong())
    }

    fun releaseScreen() {
        window!!.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onStop() {
        screen.removeCallbacks(hideControls)
        releaseScreen()
        super.onStop()
    }
}
