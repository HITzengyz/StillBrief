package com.focusinbox.app

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log

/** Keeps the bounded, per-second widget display runnable for a user-started focus session. */
class WidgetTimerService : Service() {
    companion object {
        private const val CHANNEL = "widget_timer"
        private const val NOTICE = 3
        // Accessed under TimerEngine's lock. Stop only after the service has been promoted.
        private var running: WidgetTimerService? = null

        fun request(context: Context) {
            if (running != null) return
            try {
                context.startForegroundService(Intent(context, WidgetTimerService::class.java))
            } catch (error: IllegalStateException) {
                handleStartRestriction(error)
            }
        }

        private fun handleStartRestriction(error: IllegalStateException) {
            if (Build.VERSION.SDK_INT < 31 || error !is ForegroundServiceStartNotAllowedException) throw error
            // Android may reject a background restore either at launch or at promotion.
            Log.i("WidgetTimer", "Background start deferred by Android")
        }

        fun stopRunning() {
            running?.stopSelf()
            running = null
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val c = LocaleHelper.wrap(this)
        val title = c.getString(R.string.widget_timer_running)
        val channel = NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open = PendingIntent.getActivity(this, 0, FocusWidgets.openIntent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notice = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .build()
        try {
            startForeground(NOTICE, notice)
        } catch (error: IllegalStateException) {
            handleStartRestriction(error)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        synchronized(TimerEngine) {
            running = this
            // A sticky restart or a rapid Start/End may arrive before any live display exists.
            if (!WidgetCountdown.isBound) FocusWidgets.execute { FocusWidgets.updateAll(this) }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        synchronized(TimerEngine) { if (running === this) running = null }
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
