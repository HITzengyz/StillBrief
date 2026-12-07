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
internal object CompactCountdown {
    private val handler = Handler(Looper.getMainLooper())
    private var active: Display? = null

    // Called under TimerEngine's lock after full widget updates.
    fun bind(context: Context, ids: IntArray, deadline: Long, layout: Int) {
        val previous = active
        if (previous != null && previous.deadline == deadline && previous.layout == layout && previous.ids.contentEquals(ids)) return
        unbind()
        if (ids.isEmpty() || deadline == 0L) return

        val display = Display(context.applicationContext as Application, ids, deadline, layout)
        active = display
        display.start()
    }

    fun unbind() {
        active?.stop()
        active = null
    }

    private class Display(val app: Application, val ids: IntArray, val deadline: Long, val layout: Int) : Runnable {
        private val power = app.getSystemService(PowerManager::class.java)
        private val wake = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_SCREEN_ON) run()
            }
        }

        fun start() {
            app.registerReceiver(wake, IntentFilter(Intent.ACTION_SCREEN_ON))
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
                    val left = deadline - System.currentTimeMillis()
                    if (left <= 0L) {
                        FocusWidgets.updateAll(app)
                        return@synchronized
                    }
                    val digits = RemoteViews(app.packageName, layout)
                    digits.setTextViewText(R.id.widget_time_static, WidgetState.time(left))
                    AppWidgetManager.getInstance(app).partiallyUpdateAppWidget(ids, digits)
                    handler.postDelayed(this, (left - 1) % 1000 + 1)
                }
            }
        }
    }
}
