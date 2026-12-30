package com.focusinbox.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.concurrent.Executors

/** Publishes controls and timing from the shared focus session. */
object FocusWidgets {
    const val OPEN_ACTION="com.focusinbox.app.widget.OPEN"
    const val COMMAND_ACTION="com.focusinbox.app.widget.COMMAND"
    private val handler=Handler(Looper.getMainLooper())
    private var pendingRefresh=false
    private val executor=Executors.newSingleThreadExecutor()
    fun execute(task: ()->Unit) { executor.execute(task) }
    fun refresh(context: Context) {
        synchronized(this) {
            if(pendingRefresh) return
            pendingRefresh=true
        }
        val app=context.applicationContext
        handler.postDelayed({
            synchronized(this) { pendingRefresh=false }
            execute { updateAll(app) }
        },150)
    }
    fun snapshot(context: Context): WidgetState {
        val s=Settings(context)
        // A corrupted/revoked local credential should expose setup, not break the home screen.
        val ready=try {
            val config=s.snapshot()
            config.enabled && config.ai.key.isNotBlank() && config.ai.model.isNotBlank() && Network.validUrl(config.ai.endpoint) &&
                if(config.target==DeliveryTarget.FEISHU) Network.validUrl(config.webhook,true) else LocalNotifier.status(context)==LocalNoticeStatus.READY
        } catch(_: Exception) { false }
        return Store(context).use { db ->
            val t=db.timer()
            val recent=db.batches().filter { it.instantKey.isEmpty() }
            val busy=recent.any { it.state in setOf("QUEUED","ANALYZING","RETRY_ANALYZING","READY","SENDING") }
            WidgetState(t.state,t.token,t.end,t.remaining,s.minutes,
                (if(t.state=="IDLE") s.focusMode else t.mode)==FocusMode.LOOP,db.pendingCount(),busy,ready,recent.firstOrNull()?.state.orEmpty())
        }
    }
    fun openIntent(context: Context,page: Int=0)=Intent(context,MainActivity::class.java)
        .setAction(OPEN_ACTION).setData(Uri.parse("stillbrief://widget/open/$page"))
        .putExtra("widget_page",page).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    private fun open(context: Context,page: Int)=PendingIntent.getActivity(context,page,openIntent(context,page),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun command(context: Context,id: Int,action: WidgetAction,token: Long): PendingIntent = PendingIntent.getBroadcast(context,id,
        Intent(context,WidgetActionReceiver::class.java).setAction(COMMAND_ACTION)
            .setData(Uri.parse("stillbrief://widget/$id/${action.name}/$token"))
            .putExtra("widget_action",action.name).putExtra("widget_token",token),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun perform(context: Context,action: WidgetAction,token: Long) {
        // Serialize the deadline catch-up, stale-button check and action with in-app timer controls.
        synchronized(TimerEngine) {
            val timer=Store(context).use { it.timer() }
            if(timer.state=="RUNNING" && timer.end<=System.currentTimeMillis()) TimerEngine.restore(context,updateWidgets=false)
            if(snapshot(context).allows(action,token)) when(action) {
                WidgetAction.START,WidgetAction.RESUME -> TimerEngine.start(context)
                WidgetAction.START_25 -> TimerEngine.start(context,25)
                WidgetAction.START_35 -> TimerEngine.start(context,35)
                WidgetAction.START_45 -> TimerEngine.start(context,45)
                WidgetAction.PAUSE -> TimerEngine.pause(context,token)
                WidgetAction.ANALYZE -> BatchEngine.trigger(context,token)
                WidgetAction.END -> TimerEngine.rest(context,token)
                WidgetAction.SETUP -> Unit
            }
        }
        updateAll(context)
    }
    private data class CompactFrame(val state: WidgetState, val layout: Int, val language: UiLanguage, val uiMode: Int)
    private val compactFrames = mutableMapOf<Int, CompactFrame>()

    fun updateAll(context: Context, forceCompact: Boolean=false) = synchronized(TimerEngine) {
        val manager=AppWidgetManager.getInstance(context)
        val wide=manager.getAppWidgetIds(ComponentName(context,FocusWideWidget::class.java))
        val square=manager.getAppWidgetIds(ComponentName(context,FocusSquareWidget::class.java))
        val quick=manager.getAppWidgetIds(ComponentName(context,FocusQuickWidget::class.java))
        val compact=manager.getAppWidgetIds(ComponentName(context,FocusCompactWidget::class.java))
        compactFrames.keys.retainAll(compact.toSet())
        if(wide.isEmpty() && square.isEmpty() && quick.isEmpty() && compact.isEmpty()) {
            WidgetCountdown.unbind()
            return@synchronized
        }
        var state=snapshot(context)
        if(state.timerState=="RUNNING" && state.end<=System.currentTimeMillis()) {
            // Reconcile before publishing; restore must not recursively enter this renderer.
            TimerEngine.restore(context,updateWidgets=false)
            state=snapshot(context)
        }
        val now = System.currentTimeMillis()
        val countdowns = mutableMapOf<Int, MutableList<Int>>()
        fun publishCountdown(id: Int, views: RemoteViews) {
            manager.updateAppWidget(id, views)
            countdowns.getOrPut(views.layoutId) { mutableListOf() }.add(id)
        }
        for (id in wide) publishCountdown(id, render(context, id, true, state, now))
        for (id in square) publishCountdown(id, render(context, id, false, state, now))
        if (compact.isNotEmpty()) {
            val layout = compactLayout(context)
            // Notification arrivals do not change the compact controls. Reapplying a full view here
            // lets a launcher briefly redraw old digits while its next partial update is in flight.
            val frame = CompactFrame(state.copy(pending=0), layout, Settings(context).language, context.resources.configuration.uiMode)
            for (id in compact) {
                if (forceCompact || compactFrames[id] != frame) {
                    manager.updateAppWidget(id, renderCompact(context, id, state, now, layout))
                    compactFrames[id] = frame
                }
                countdowns.getOrPut(layout) { mutableListOf() }.add(id)
            }
        }
        for (id in quick) manager.updateAppWidget(id, renderQuick(context, id, state, now))
        WidgetCountdown.bind(context, countdowns, if (state.timerState == "RUNNING") state.end else 0L)
    }
    /** Fixed variants survive launcher configuration; SYSTEM resources remain owned by the host. */
    private fun layout(context: Context,wide: Boolean?=null): Int = when(Appearance.mode(context)) {
        AppearanceMode.SYSTEM -> when(wide) { true -> R.layout.widget_wide; false -> R.layout.widget_square; null -> R.layout.widget_quick }
        AppearanceMode.LIGHT -> when(wide) { true -> R.layout.widget_wide_light; false -> R.layout.widget_square_light; null -> R.layout.widget_quick_light }
        AppearanceMode.DARK -> when(wide) { true -> R.layout.widget_wide_dark; false -> R.layout.widget_square_dark; null -> R.layout.widget_quick_dark }
    }
    fun render(context: Context,id: Int,wide: Boolean,state: WidgetState,now: Long=System.currentTimeMillis(),elapsed: Long=SystemClock.elapsedRealtime()): RemoteViews {
        val c=LocaleHelper.wrap(context)
        val views=RemoteViews(context.packageName,layout(context,wide))
        // Launchers may reapply these layouts over a running Chronometer from an older version.
        views.setChronometer(R.id.widget_timer,elapsed,null,false)
        views.setViewVisibility(R.id.widget_timer,View.GONE)
        views.setViewVisibility(R.id.widget_time_static,View.VISIBLE)
        bindCountdown(context,views,state,now)
        views.setTextViewText(R.id.widget_mode,c.getString(if(state.loop) R.string.widget_loop else R.string.widget_single))
        if(!wide) views.setTextViewText(R.id.widget_brand,c.getString(R.string.app_name))
        val failed=state.lastState in setOf("FAILED","SEND_FAILED","UNCERTAIN")
        val status=when {
            !state.ready -> R.string.widget_setup_hint
            state.busy -> R.string.widget_analyzing
            failed -> R.string.widget_failed
            state.timerState=="PAUSED" -> R.string.widget_paused
            state.timerState=="RUNNING" -> R.string.widget_focusing
            state.lastState=="DONE" -> R.string.widget_delivered
            state.lastState=="EMPTY" -> R.string.widget_quiet
            else -> R.string.widget_idle
        }
        views.setTextViewText(R.id.widget_status,c.getString(status))
        val statusPage=when(status) { R.string.widget_setup_hint -> 2; R.string.widget_failed -> 1; else -> 0 }
        views.setOnClickPendingIntent(R.id.widget_status,open(context,statusPage))
        val primary=when(state.primary) {
            WidgetAction.START -> R.string.widget_start
            WidgetAction.RESUME -> R.string.widget_resume
            WidgetAction.ANALYZE -> if(state.busy) R.string.widget_analyzing else R.string.widget_analyze
            else -> R.string.widget_setup
        }
        views.setTextViewText(R.id.widget_primary,c.getString(primary))
        views.setBoolean(R.id.widget_primary,"setEnabled",state.primaryEnabled)
        views.setFloat(R.id.widget_primary,"setAlpha",if(state.primaryEnabled) 1f else 0.45f)
        views.setOnClickPendingIntent(R.id.widget_primary,if(state.primary==WidgetAction.SETUP) open(context,2) else command(context,id,state.primary,state.token))
        views.setViewVisibility(R.id.widget_secondary,if(state.active) View.VISIBLE else View.GONE)
        views.setTextViewText(R.id.widget_secondary,c.getString(if(wide) R.string.widget_end_compact else R.string.widget_end))
        views.setOnClickPendingIntent(R.id.widget_secondary,command(context,id,WidgetAction.END,state.token))
        return views
    }
    private fun compactLayout(context: Context) = when(Appearance.mode(context)) {
        AppearanceMode.SYSTEM -> R.layout.widget_compact
        AppearanceMode.LIGHT -> R.layout.widget_compact_light
        AppearanceMode.DARK -> R.layout.widget_compact_dark
    }

    fun renderCompact(context: Context,id: Int,state: WidgetState,now: Long=System.currentTimeMillis(),layout: Int=compactLayout(context)): RemoteViews {
        val c=LocaleHelper.wrap(context)
        val views=RemoteViews(context.packageName,layout)
        bindCountdown(context,views,state,now)
        // One full-size button fits two cells. Ending remains available even if setup changed.
        val action=if(state.timerState=="RUNNING") WidgetAction.END else state.primary
        val label=when(action) {
            WidgetAction.START -> R.string.widget_start
            WidgetAction.RESUME -> R.string.quick_resume
            WidgetAction.END -> R.string.compact_end
            else -> R.string.compact_setup
        }
        views.setTextViewText(R.id.widget_primary,c.getString(label))
        views.setContentDescription(R.id.widget_primary,c.getString(if(action==WidgetAction.END) R.string.widget_end else label))
        views.setOnClickPendingIntent(R.id.widget_primary,if(action==WidgetAction.SETUP) open(context,2) else command(context,id,action,state.token))
        val failed=state.lastState in setOf("FAILED","SEND_FAILED","UNCERTAIN")
        val status=when {
            !state.ready -> R.string.compact_setup
            state.busy -> R.string.widget_analyzing
            failed -> R.string.compact_failed
            state.timerState=="PAUSED" -> R.string.widget_paused
            else -> if(state.loop) R.string.widget_loop else R.string.widget_single
        }
        views.setTextViewText(R.id.widget_status,c.getString(status))
        views.setOnClickPendingIntent(R.id.widget_status,open(context,if(!state.ready) 2 else if(failed) 1 else 0))
        return views
    }
    private fun bindCountdown(context: Context, views: RemoteViews, state: WidgetState, now: Long) {
        views.setTextViewText(R.id.widget_time_static, WidgetState.time(state.remainingAt(now)))
        views.setContentDescription(R.id.widget_time_area, LocaleHelper.wrap(context).getString(R.string.widget_open_focus))
        views.setOnClickPendingIntent(R.id.widget_time_area, open(context, 0))
    }
    private fun bindCheckTime(context: Context,views: RemoteViews,state: WidgetState,now: Long,elapsed: Long) {
        val c=LocaleHelper.wrap(context)
        val left=state.remainingAt(now)
        val running=state.timerState=="RUNNING"
        val checkTime=if(running && state.end>now)
            SimpleDateFormat("HH:mm",c.resources.configuration.locales[0]).format(Date(state.end)) else null
        val text=when {
            checkTime!=null -> c.getString(R.string.widget_check_at,checkTime)
            running -> c.getString(R.string.widget_check_due)
            else -> WidgetState.time(left)
        }
        // Stop and hide an already-running host Chronometer even when RemoteViews is reapplied.
        views.setChronometer(R.id.widget_timer,elapsed,null,false)
        views.setViewVisibility(R.id.widget_timer,View.GONE)
        views.setViewVisibility(R.id.widget_time_static,View.VISIBLE)
        views.setTextViewText(R.id.widget_time_static,text)
        views.setOnClickPendingIntent(R.id.widget_time_area,open(context,0))
        views.setContentDescription(R.id.widget_time_area,when {
            checkTime!=null -> c.getString(R.string.widget_open_check_time,checkTime)
            running -> c.getString(R.string.widget_check_due)
            else -> c.getString(R.string.widget_open_focus)
        })
    }
    fun renderQuick(context: Context,id: Int,state: WidgetState,now: Long=System.currentTimeMillis(),elapsed: Long=SystemClock.elapsedRealtime()): RemoteViews {
        val c=LocaleHelper.wrap(context)
        val views=RemoteViews(context.packageName,layout(context))
        views.setViewVisibility(R.id.widget_quick_presets,if(state.ready && !state.active) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_quick_active,if(state.ready && state.active) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_quick_setup,if(state.ready) View.GONE else View.VISIBLE)
        for((viewId,minutes,action) in listOf(
            Triple(R.id.widget_preset_25,25,WidgetAction.START_25),
            Triple(R.id.widget_preset_35,35,WidgetAction.START_35),
            Triple(R.id.widget_preset_45,45,WidgetAction.START_45))) {
            views.setContentDescription(viewId,c.getString(R.string.quick_preset_description,minutes))
            views.setOnClickPendingIntent(viewId,command(context,id,action,state.token))
        }
        bindCheckTime(context,views,state,now,elapsed)
        val paused=state.timerState=="PAUSED"
        views.setTextViewText(R.id.widget_primary,c.getString(if(paused) R.string.quick_resume else R.string.quick_pause))
        views.setOnClickPendingIntent(R.id.widget_primary,command(context,id,if(paused) WidgetAction.RESUME else WidgetAction.PAUSE,state.token))
        views.setTextViewText(R.id.widget_quick_setup,c.getString(R.string.quick_setup))
        views.setOnClickPendingIntent(R.id.widget_quick_setup,open(context,2))
        return views
    }

}

open class FocusWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context,manager: AppWidgetManager,ids: IntArray) {
        val result=goAsync()
        FocusWidgets.execute {
            try {
                TimerEngine.restore(context,updateWidgets=false)
                FocusWidgets.updateAll(context,forceCompact=true)
            } finally { result.finish() }
        }
    }
    override fun onDeleted(context: Context, appWidgetIds: IntArray) { FocusWidgets.refresh(context) }
    override fun onAppWidgetOptionsChanged(context: Context,manager: AppWidgetManager,id: Int,options: Bundle) { FocusWidgets.refresh(context) }
}
class FocusWideWidget : FocusWidgetProvider()
class FocusSquareWidget : FocusWidgetProvider()
class FocusQuickWidget : FocusWidgetProvider()
class FocusCompactWidget : FocusWidgetProvider()

class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        val action=if(intent.action==FocusWidgets.COMMAND_ACTION)
            WidgetAction.entries.firstOrNull { it.name==intent.getStringExtra("widget_action") } ?: return else null
        if(action==null && intent.action !in setOf(Intent.ACTION_TIME_CHANGED,Intent.ACTION_TIMEZONE_CHANGED,Intent.ACTION_LOCALE_CHANGED,Intent.ACTION_MY_PACKAGE_REPLACED)) return
        val result=goAsync()
        FocusWidgets.execute {
            try {
                if(action!=null) FocusWidgets.perform(context,action,intent.getLongExtra("widget_token",-1))
                else TimerEngine.restore(context)
            } finally { result.finish() }
        }
    }
}
