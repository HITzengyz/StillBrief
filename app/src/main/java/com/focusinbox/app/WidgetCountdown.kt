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

/** Updates only the digits and optional progress strip. A delayed callback always reads the remaining wall-clock time. */
internal object WidgetCountdown {
    private val handler = Handler(Looper.getMainLooper())
    private var active: Display? = null
    val isBound get() = active != null

    // Called under TimerEngine's lock after full widget updates.
    fun bind(context: Context, groups: Map<WidgetTick, List<Int>>, deadline: Long, publishedAt: Long, span: Long) {
        val previous = active
        if (previous != null && previous.deadline == deadline && previous.groups == groups && previous.span == span) return
        if (groups.isEmpty() || deadline == 0L) {
            unbind()
            return
        }
        previous?.stop()

        val display = Display(context.applicationContext as Application, groups, deadline, span)
        active = display
        display.start(publishedAt)
        WidgetTimerService.request(context)
    }

    fun unbind() {
        active?.stop()
        active = null
        WidgetTimerService.stopRunning()
    }

    private class Display(val app: Application, val groups: Map<WidgetTick, List<Int>>, val deadline: Long, val span: Long) : Runnable {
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

        fun start(publishedAt: Long) {
            app.registerReceiver(wake, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_USER_PRESENT) })
            // A complete frame already contains the time. Wait for the first changed digit.
            scheduleNext(publishedAt)
        }

        private fun scheduleNext(now: Long) {
            val nextTick = now + (deadline - now - 1) % 1000 + 1
            handler.postDelayed(this, (nextTick - System.currentTimeMillis()).coerceAtLeast(1))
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
                    if (FocusWidgets.needsSteadyFrame) {
                        FocusWidgets.updateAll(app)
                        if (active === this) scheduleNext(now)
                        return@synchronized
                    }
                    val text = WidgetState.time(left)
                    val manager = AppWidgetManager.getInstance(app)
                    for ((tick, ids) in groups) {
                        val update = RemoteViews(app.packageName, tick.layout)
                        if(tick.digits) update.setTextViewText(R.id.widget_time_static, text)
                        if(tick.bar) update.setProgressBar(R.id.widget_progress,1000,progressValue(left,span),false)
                        manager.partiallyUpdateAppWidget(ids.toIntArray(), update)
                    }
                    scheduleNext(now)
                }
            }
        }
    }
}
