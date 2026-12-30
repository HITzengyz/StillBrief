package com.focusinbox.app

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.widget.RemoteViews

/** Updates only the digits. A delayed callback always reads the remaining wall-clock time. */
internal object WidgetCountdown {
    private val handler = Handler(Looper.getMainLooper())
    private var active: Display? = null
    val isBound get() = active != null

    // Called under TimerEngine's lock after full widget updates.
    fun bind(context: Context, groups: Map<Int, List<Int>>, deadline: Long) {
        val previous = active
        if (previous != null && previous.deadline == deadline && previous.groups == groups) return
        if (groups.isEmpty() || deadline == 0L) {
            unbind()
            return
        }
        previous?.stop()

        val display = Display(context.applicationContext as Application, groups, deadline)
        active = display
        display.start()
        WidgetTimerService.request(context)
    }

    fun unbind() {
        active?.stop()
        active = null
        WidgetTimerService.stopRunning()
    }

    private class Display(val app: Application, val groups: Map<Int, List<Int>>, val deadline: Long) : Runnable {
        private val power = app.getSystemService(PowerManager::class.java)
        private val wake = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                FocusWidgets.execute {
                    synchronized(TimerEngine) {
                        if (active !== this@Display) return@synchronized
                        // Some launchers restore their last full RemoteViews when the screen unlocks.
                        FocusWidgets.updateAll(app, forceCompact=true)
                        run()
                    }
                }
            }
        }

        fun start() {
            app.registerReceiver(wake, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_USER_PRESENT) })
            run()
        }

        fun stop() {
            handler.removeCallbacks(this)
            app.unregisterReceiver(wake)
        }

        override fun run() {
            FocusWidgets.execute {
                synchronized(TimerEngine) {
                    if (active !== this) return@synchronized
                    handler.removeCallbacks(this)
                    if (!power.isInteractive) return@synchronized
                    val now = System.currentTimeMillis()
                    val left = deadline - now
                    if (left <= 0L) {
                        FocusWidgets.updateAll(app)
                        return@synchronized
                    }
                    val text = WidgetState.time(left)
                    val manager = AppWidgetManager.getInstance(app)
                    for ((layout, ids) in groups) {
                        val digits = RemoteViews(app.packageName, layout)
                        digits.setTextViewText(R.id.widget_time_static, text)
                        manager.partiallyUpdateAppWidget(ids.toIntArray(), digits)
                    }
                    val nextTick = now + (left - 1) % 1000 + 1
                    handler.postDelayed(this, (nextTick - System.currentTimeMillis()).coerceAtLeast(1))
                }
            }
        }
    }
}
