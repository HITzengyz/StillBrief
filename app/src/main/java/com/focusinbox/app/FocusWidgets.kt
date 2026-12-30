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
    internal fun ready(context: Context,target: DeliveryTarget): Boolean {
        val s=Settings(context)
        val config=readCredential { s.snapshot(target) } ?: return false
        return config.enabled && config.ai.key.isNotBlank() && config.ai.model.isNotBlank() && Network.validUrl(config.ai.endpoint) &&
            if(target==DeliveryTarget.FEISHU) Network.validUrl(config.webhook,true) else LocalNotifier.status(context)==LocalNoticeStatus.READY
    }
    fun snapshot(context: Context): WidgetState = snapshot(context) { ready(context,it) }
    private fun snapshot(context: Context,check: (DeliveryTarget)->Boolean): WidgetState {
        val s=Settings(context)
        return Store(context).use { db ->
            val t=db.timer()
            val profile=db.activePreset()
            val report=db.focusReport()
            val ready=check(profile?.target ?: s.destination)
            WidgetState(t.state,t.token,t.end,t.remaining,s.minutes,
                (if(t.state=="IDLE") s.focusMode else t.mode)==FocusMode.LOOP,db.pendingCount(),report.busy,ready,report.status,profile)
        }
    }
    private fun forWidget(state: WidgetState,preset: FocusPreset?,check: (DeliveryTarget)->Boolean): WidgetState =
        if(state.active || preset==null) state else state.copy(minutes=preset.minutes,loop=preset.mode==FocusMode.LOOP,
            ready=check(preset.target),preset=preset)

    fun openIntent(context: Context,page: Int=0)=Intent(context,MainActivity::class.java)
        .setAction(OPEN_ACTION).setData(Uri.parse("stillbrief://widget/open/$page"))
        .putExtra("widget_page",page).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    private fun open(context: Context,page: Int)=PendingIntent.getActivity(context,page,openIntent(context,page),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun command(context: Context,id: Int,action: WidgetAction,token: Long,planKey: String=""): PendingIntent = PendingIntent.getBroadcast(context,id,
        Intent(context,WidgetActionReceiver::class.java).setAction(COMMAND_ACTION)
            .setData(Uri.parse("stillbrief://widget/$id/${action.name}/$token/$planKey"))
            .putExtra("widget_id",id).putExtra("preset_key",planKey)
            .putExtra("widget_action",action.name).putExtra("widget_token",token),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun perform(context: Context,action: WidgetAction,token: Long,widgetId: Int=0,planKey: String="") {
        // Serialize the deadline catch-up, stale-button check and action with in-app timer controls.
        synchronized(TimerEngine) {
            val timer=Store(context).use { it.timer() }
            if(timer.state=="RUNNING" && timer.end<=System.currentTimeMillis()) TimerEngine.restore(context,updateWidgets=false)
            val slot=when(action) {
                WidgetAction.START -> 0
                WidgetAction.START_25 -> 25
                WidgetAction.START_35 -> 35
                WidgetAction.START_45 -> 45
                else -> null
            }
            val plan=if(slot!=null && widgetId!=0) Store(context).use { it.widgetBindings()[widgetId]?.get(slot) } else null
            val state=forWidget(snapshot(context),plan) { ready(context,it) }
            if(planKey==plan?.actionKey.orEmpty() && state.allows(action,token)) when(action) {
                WidgetAction.START,WidgetAction.START_25,WidgetAction.START_35,WidgetAction.START_45 ->
                    if(plan!=null) TimerEngine.startPreset(context,plan) else TimerEngine.start(context,slot?.takeIf { it>0 })
                WidgetAction.RESUME -> TimerEngine.start(context)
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
        // Reading a target checks an encrypted credential. Do it once per target per refresh.
        val checks=mutableMapOf<DeliveryTarget,Boolean>()
        fun configured(target: DeliveryTarget)=checks.getOrPut(target) { ready(context,target) }
        var state=snapshot(context,::configured)
        if(state.timerState=="RUNNING" && state.end<=System.currentTimeMillis()) {
            // Reconcile before publishing; restore must not recursively enter this renderer.
            TimerEngine.restore(context,updateWidgets=false)
            state=snapshot(context,::configured)
        }
        val now = System.currentTimeMillis()
        val countdowns = mutableMapOf<Int, MutableList<Int>>()
        fun publishCountdown(id: Int, views: RemoteViews) {
            manager.updateAppWidget(id, views)
            countdowns.getOrPut(views.layoutId) { mutableListOf() }.add(id)
        }
        val bindings=if(state.active) emptyMap() else Store(context).use { it.widgetBindings() }
        fun panel(id: Int)=forWidget(state,bindings[id]?.get(0),::configured)
        for (id in wide) publishCountdown(id, render(context, id, true, panel(id), now))
        for (id in square) publishCountdown(id, render(context, id, false, panel(id), now))
        if (compact.isNotEmpty()) {
            val layout = compactLayout(context)
            // Notification arrivals do not change the compact controls. Reapplying a full view here
            // lets a launcher briefly redraw old digits while its next partial update is in flight.
            val language=Settings(context).language
            for (id in compact) {
                val panel=panel(id)
                val frame = CompactFrame(panel.copy(pending=0),layout,language,context.resources.configuration.uiMode)
                if (forceCompact || compactFrames[id] != frame) {
                    manager.updateAppWidget(id, renderCompact(context, id, panel, now, layout))
                    compactFrames[id] = frame
                }
                countdowns.getOrPut(layout) { mutableListOf() }.add(id)
            }
        }
        for (id in quick) manager.updateAppWidget(id, renderQuick(context,id,state,now,plans=bindings[id].orEmpty(),check=::configured))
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
        views.setTextViewText(R.id.widget_mode,state.preset?.title(c) ?: c.getString(if(state.loop) R.string.widget_loop else R.string.widget_single))
        if(!wide) views.setTextViewText(R.id.widget_brand,c.getString(R.string.app_name))
        val issue=widgetIssue(state.lastState)
        val status=when {
            !state.ready -> R.string.widget_setup_hint
            issue!=null -> issue
            state.busy -> R.string.widget_analyzing
            state.timerState=="PAUSED" -> R.string.widget_paused
            state.timerState=="RUNNING" -> R.string.widget_focusing
            state.lastState=="DONE" -> R.string.widget_delivered
            state.lastState=="EMPTY" -> R.string.widget_quiet
            state.lastState=="NO_NEW" -> R.string.focus_empty_small
            else -> R.string.widget_idle
        }
        views.setTextViewText(R.id.widget_status,c.getString(status))
        val statusPage=when { !state.ready -> 2; issue!=null -> 1; else -> 0 }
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
        views.setOnClickPendingIntent(R.id.widget_primary,if(state.primary==WidgetAction.SETUP) open(context,2) else command(context,id,state.primary,state.token,if(state.active) "" else state.preset?.actionKey.orEmpty()))
        views.setViewVisibility(R.id.widget_secondary,if(state.active) View.VISIBLE else View.GONE)
        views.setTextViewText(R.id.widget_secondary,c.getString(if(wide) R.string.widget_end_compact else R.string.widget_end))
        views.setOnClickPendingIntent(R.id.widget_secondary,command(context,id,WidgetAction.END,state.token))
        return views
    }
    private fun widgetIssue(state: String,compact: Boolean=false): Int? = when(state) {
        "FAILED" -> if(compact) R.string.compact_failed else R.string.focus_failed
        "SEND_FAILED" -> if(compact) R.string.compact_unsent else R.string.focus_unsent
        "UNCERTAIN" -> if(compact) R.string.compact_uncertain else R.string.focus_uncertain
        "WAITING_RETRY" -> R.string.focus_retrysmall
        "GAP" -> R.string.focus_gap_small
        else -> null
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
        views.setOnClickPendingIntent(R.id.widget_primary,if(action==WidgetAction.SETUP) open(context,2) else command(context,id,action,state.token,if(state.active) "" else state.preset?.actionKey.orEmpty()))
        val issue=widgetIssue(state.lastState,compact=true)
        val status=when {
            !state.ready -> R.string.compact_setup
            issue!=null -> issue
            state.busy -> R.string.widget_analyzing
            state.timerState=="PAUSED" -> R.string.widget_paused
            else -> if(state.loop) R.string.widget_loop else R.string.widget_single
        }
        val custom=state.preset?.takeIf { state.ready && issue==null && !state.busy && state.timerState!="PAUSED" }
        views.setTextViewText(R.id.widget_status,custom?.title(c) ?: c.getString(status))
        views.setOnClickPendingIntent(R.id.widget_status,open(context,if(!state.ready) 2 else if(issue!=null) 1 else 0))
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
    fun renderQuick(context: Context,id: Int,state: WidgetState,now: Long=System.currentTimeMillis(),elapsed: Long=SystemClock.elapsedRealtime(),plans: Map<Int,FocusPreset> = emptyMap(),
                    check: (DeliveryTarget)->Boolean={ ready(context,it) }): RemoteViews {
        val c=LocaleHelper.wrap(context)
        val views=RemoteViews(context.packageName,layout(context))
        val slotsReady=plans.mapValues { check(it.value.target) }
        val available=state.ready || (!state.active && slotsReady.values.any { it })
        views.setViewVisibility(R.id.widget_quick_presets,if(available && !state.active) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_quick_active,if(state.ready && state.active) View.VISIBLE else View.GONE)
        views.setViewVisibility(R.id.widget_quick_setup,if(available) View.GONE else View.VISIBLE)
        for((viewId,minutes,action) in listOf(
            Triple(R.id.widget_preset_25,25,WidgetAction.START_25),
            Triple(R.id.widget_preset_35,35,WidgetAction.START_35),
            Triple(R.id.widget_preset_45,45,WidgetAction.START_45))) {
            val plan=plans[minutes]
            val enabled=slotsReady[minutes] ?: state.ready
            val description=if(plan==null) c.getString(R.string.quick_preset_description,minutes)
                else plan.title(c)+" · "+c.getString(R.string.quick_preset_description,plan.minutes)
            views.setContentDescription(viewId,if(enabled) description else c.getString(R.string.widget_setup_hint))
            views.setTextViewText(viewId,if(!enabled) c.getString(R.string.compact_setup) else plan?.title(c) ?: minutes.toString())
            views.setOnClickPendingIntent(viewId,if(enabled) command(context,id,action,state.token,plan?.actionKey.orEmpty()) else open(context,2))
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
    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        Store(context).use { it.forgetWidgets(appWidgetIds) }
        FocusWidgets.refresh(context)
    }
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
                if(action!=null) FocusWidgets.perform(context,action,intent.getLongExtra("widget_token",-1),
                    intent.getIntExtra("widget_id",0),intent.getStringExtra("preset_key").orEmpty())
                else TimerEngine.restore(context)
            } finally { result.finish() }
        }
    }
}
