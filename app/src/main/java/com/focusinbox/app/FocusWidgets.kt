package com.focusinbox.app

import android.animation.ValueAnimator
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
    private val taps=WidgetTapGuard()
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
            val access=when {
                !context.notificationAccess() -> WidgetAccess.MISSING
                !InboxListener.connected -> WidgetAccess.DISCONNECTED
                else -> WidgetAccess.CONNECTED
            }
            val ready=access!=WidgetAccess.MISSING && check(profile?.target ?: s.destination)
            WidgetState(t.state,t.token,t.end,t.remaining,s.minutes,
                (if(t.state=="IDLE") s.focusMode else t.mode)==FocusMode.LOOP,db.pendingCount(),report.busy,ready,report.status,profile,access,
                t.completedRounds,db.roundSpan(t,System.currentTimeMillis()))
        }
    }
    private fun forWidget(state: WidgetState,preset: FocusPreset?,check: (DeliveryTarget)->Boolean): WidgetState =
        if(state.active || preset==null) state else state.copy(minutes=preset.minutes,loop=preset.mode==FocusMode.LOOP,
            ready=state.access!=WidgetAccess.MISSING && check(preset.target),preset=preset)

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
    fun perform(context: Context,action: WidgetAction,token: Long,widgetId: Int=0,planKey: String="",
                receivedAt: Long=SystemClock.elapsedRealtime()) {
        // Serialize the deadline catch-up, stale-button check and action with in-app timer controls.
        synchronized(TimerEngine) {
            val timer=Store(context).use { it.timer() }
            if(timer.due(System.currentTimeMillis())) TimerEngine.restore(context,updateWidgets=false)
            if(taps.blocks(widgetId,token,receivedAt)) return
            val slot=when(action) {
                WidgetAction.START -> 0
                WidgetAction.START_25 -> 25
                WidgetAction.START_35 -> 35
                WidgetAction.START_45 -> 45
                else -> null
            }
            val plan=if(slot!=null && widgetId!=0) Store(context).use { it.widgetBindings()[widgetId]?.get(slot) } else null
            val state=forWidget(snapshot(context),plan) { ready(context,it) }
            if(planKey!=plan?.actionKey.orEmpty() || !state.allows(action,token)) return@synchronized
            when(action) {
                WidgetAction.START,WidgetAction.START_25,WidgetAction.START_35,WidgetAction.START_45 ->
                    if(plan!=null) TimerEngine.startPreset(context,plan) else TimerEngine.start(context,slot?.takeIf { it>0 },expectedToken=token)
                WidgetAction.RESUME -> TimerEngine.start(context,expectedToken=token)
                WidgetAction.PAUSE -> TimerEngine.pause(context,token)
                WidgetAction.ANALYZE -> BatchEngine.trigger(context,token)
                WidgetAction.END -> TimerEngine.rest(context,token)
                WidgetAction.SETUP -> Unit
            }
            // The second tap can already carry the NEW token. An old-token check alone misses it.
            if(widgetId!=0 && action!=WidgetAction.ANALYZE) {
                val next=Store(context).use { it.timer().token }
                if(next!=token) {
                    val fromPresetButton=slot!=null && slot>0
                    taps.changed(widgetId,next,SystemClock.elapsedRealtime(),fromPresetButton)
                    if(fromPresetButton) {
                        // Preset buttons 25/35 turn into an Activity link. Restore it after the tap window.
                        val app=context.applicationContext
                        handler.postDelayed({ execute { updateAll(app) } },WidgetTapGuard.WINDOW_MS)
                    }
                }
            }
        }
        updateAll(context)
    }
    // Only visible state changes animate. Per-second updates and wake-up redraws are independent.
    private data class Frame(val state: WidgetState,val layout: Int,val language: UiLanguage,val uiMode: Int,val look: WidgetLook,
                             val slots: Map<Int,FocusPreset> = emptyMap())
    private val frames=mutableMapOf<Int,Frame>()
    // Launchers merge partial digit updates into the previous full RemoteViews. Replace its
    // setDisplayedChild action once before the next tick, or it animates again every second.
    internal var needsSteadyFrame=false
        private set

    fun updateAll(context: Context, forceCompact: Boolean=false) = synchronized(TimerEngine) {
        val manager=AppWidgetManager.getInstance(context)
        val wide=manager.getAppWidgetIds(ComponentName(context,FocusWideWidget::class.java))
        val square=manager.getAppWidgetIds(ComponentName(context,FocusSquareWidget::class.java))
        val quick=manager.getAppWidgetIds(ComponentName(context,FocusQuickWidget::class.java))
        val compact=manager.getAppWidgetIds(ComponentName(context,FocusCompactWidget::class.java))
        val today=manager.getAppWidgetIds(ComponentName(context,FocusTodayWidget::class.java))
        frames.keys.retainAll((wide+square+quick+compact+today).toSet())
        if(wide.isEmpty() && square.isEmpty() && quick.isEmpty() && compact.isEmpty() && today.isEmpty()) {
            needsSteadyFrame=false
            WidgetCountdown.unbind()
            PlannerWidget.refresh(context,manager)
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
        val countdowns = mutableMapOf<WidgetTick, MutableList<Int>>()
        val bindings=if(state.active) emptyMap() else Store(context).use { it.widgetBindings() }
        val language=Settings(context).language
        val uiMode=context.resources.configuration.uiMode
        val motion=!forceCompact && ValueAnimator.areAnimatorsEnabled() &&
            context.getSystemService(PowerManager::class.java).isInteractive
        var animatingCountdown=false
        fun transition(id: Int, frame: Frame): Boolean {
            val previous=frames[id]
            return motion && previous!=null && previous.layout==frame.layout && previous!=frame
        }
        val agenda=if(today.isEmpty()) null else Store(context).use { db ->
            val book=db.book(dayOf(now))
            todayText(LocaleHelper.wrap(context),book,db.agenda(now,book),now)
        }
        fun publish(id: Int, wideLayout: Boolean?,todayText: TodayText?=null) {
            val panel=forWidget(state,bindings[id]?.get(0),::configured)
            val tall=todayText!=null && todayIsTall(context,manager.getAppWidgetOptions(id))
            val layout=if(todayText!=null) todayLayout(tall) else if(wideLayout==null) compactLayout(context) else layout(context,wideLayout)
            val look=WidgetLook.read(context,id)
            val frame=Frame(panel.copy(pending=0),layout,language,uiMode,look)
            // The compact controls are unchanged by new notifications. Leave the live digits alone.
            if(wideLayout!=null || forceCompact || needsSteadyFrame || frames[id]!=frame) {
                val views=if(wideLayout==null) renderCompact(context,id,panel,now,layout,look)
                    else render(context,id,wideLayout,panel,now,look=look,today=todayText,tall=tall)
                if(transition(id,frame)) {
                    views.setDisplayedChild(R.id.widget_root,0)
                    animatingCountdown=true
                }
                manager.updateAppWidget(id,views)
                frames[id]=frame
            }
            countdowns.getOrPut(WidgetTick(layout,true,look.style==WidgetStyle.PROGRESS)) { mutableListOf() }.add(id)
        }
        for(id in today) publish(id,true,agenda)
        for(id in wide) publish(id,true)
        for(id in square) publish(id,false)
        for(id in compact) publish(id,null)
        for(id in quick) {
            val plans=bindings[id].orEmpty()
            val look=WidgetLook.read(context,id)
            val frame=Frame(state.copy(pending=0),layout(context),language,uiMode,look,plans)
            if(look.style==WidgetStyle.PROGRESS) countdowns.getOrPut(WidgetTick(frame.layout,false,true)) { mutableListOf() }.add(id)
            val views=renderQuick(context,id,state,now,plans=plans,check=::configured,animate=transition(id,frame),look=look)
            if(taps.blocksLink(id,state.token,SystemClock.elapsedRealtime())) {
                views.setOnClickPendingIntent(R.id.widget_time_area,null)
                views.setOnClickPendingIntent(R.id.widget_status,null)
            }
            manager.updateAppWidget(id,views)
            frames[id]=frame
        }
        PlannerWidget.refresh(context,manager)
        needsSteadyFrame=animatingCountdown && state.timerState=="RUNNING"
        WidgetCountdown.bind(context, countdowns, if (state.timerState == "RUNNING") state.end else 0L, now,state.span)
    }
    /** Fixed variants survive launcher configuration; SYSTEM resources remain owned by the host. */
    private fun layout(context: Context,wide: Boolean?=null): Int = when(Appearance.mode(context)) {
        AppearanceMode.SYSTEM -> when(wide) { true -> R.layout.widget_wide; false -> R.layout.widget_square; null -> R.layout.widget_quick }
        AppearanceMode.LIGHT -> when(wide) { true -> R.layout.widget_wide_light; false -> R.layout.widget_square_light; null -> R.layout.widget_quick_light }
        AppearanceMode.DARK -> when(wide) { true -> R.layout.widget_wide_dark; false -> R.layout.widget_square_dark; null -> R.layout.widget_quick_dark }
    }
    // Keep the full frame and partial timer updates on one layout ID. A 4×2 cell
    // can be nearly square on a tall launcher. Android republishes on rotation/resize.
    private fun todayLayout(tall:Boolean)=if(tall) R.layout.widget_today_tall else R.layout.widget_today
    internal fun todayIsTall(context:Context,options:Bundle):Boolean {
        val landscape=context.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE
        return options.getInt(if(landscape) AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                              else AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)>=216
    }
    fun render(context: Context,id: Int,wide: Boolean,state: WidgetState,now: Long=System.currentTimeMillis(),elapsed: Long=SystemClock.elapsedRealtime(),look: WidgetLook=WidgetLook.read(context,id),today: TodayText?=null,tall:Boolean=false): RemoteViews {
        val c=LocaleHelper.wrap(context)
        val views=RemoteViews(context.packageName,if(today!=null) todayLayout(tall) else layout(context,wide))
        // Launchers may reapply these layouts over a running Chronometer from an older version.
        if(today==null) {
            views.setChronometer(R.id.widget_timer,elapsed,null,false)
            views.setViewVisibility(R.id.widget_timer,View.GONE)
        } else {
            views.setTextViewText(R.id.today_title,today.title)
            views.setTextViewText(R.id.today_detail,today.detail)
            views.setOnClickPendingIntent(R.id.today_open,open(context,TODAY_PAGE))
            val running=state.timerState=="RUNNING"
            views.setViewVisibility(R.id.today_pause,if(running) View.VISIBLE else View.GONE)
            views.setTextViewText(R.id.today_pause,c.getString(R.string.task_pause))
            views.setOnClickPendingIntent(R.id.today_pause,if(running) command(context,id,WidgetAction.PAUSE,state.token) else null)
        }
        views.setViewVisibility(R.id.widget_time_static,View.VISIBLE)
        bindCountdown(context,views,state,now)
        views.setTextViewText(R.id.widget_mode,state.preset?.title(c) ?: c.getString(if(state.loop) R.string.widget_loop else R.string.widget_single))
        if(!wide) views.setTextViewText(R.id.widget_brand,c.getString(R.string.app_name))
        val issue=state.problem(false)
        // On narrow launchers, prioritize the entire actionable status over the mode label.
        if(wide) views.setViewVisibility(R.id.widget_mode,if(issue!=null || state.busy || (today!=null && !tall && state.active)) View.GONE else View.VISIBLE)
        val status=issue ?: when {
            state.busy -> R.string.widget_analyzing
            state.timerState=="PAUSED" -> R.string.widget_paused
            state.timerState=="RUNNING" -> R.string.widget_focusing
            state.lastState=="DONE" -> R.string.widget_delivered
            state.lastState=="EMPTY" -> R.string.widget_quiet
            state.lastState=="NO_NEW" -> R.string.focus_empty_small
            else -> R.string.widget_idle
        }
        bindStatus(c,views,state,status,issue)
        val primary=when(state.primary) {
            WidgetAction.START -> R.string.widget_start
            WidgetAction.RESUME -> R.string.widget_resume
            WidgetAction.ANALYZE -> if(state.busy) R.string.widget_analyzing else R.string.widget_analyze
            else -> state.setupLabel(false)
        }
        views.setTextViewText(R.id.widget_primary,c.getString(primary))
        views.setBoolean(R.id.widget_primary,"setEnabled",state.primaryEnabled)
        views.setFloat(R.id.widget_primary,"setAlpha",if(state.primaryEnabled) 1f else 0.45f)
        views.setOnClickPendingIntent(R.id.widget_primary,if(state.primary==WidgetAction.SETUP) open(context,2) else command(context,id,state.primary,state.token,if(state.active) "" else state.preset?.actionKey.orEmpty()))
        views.setViewVisibility(R.id.widget_secondary,if(state.active) View.VISIBLE else View.GONE)
        views.setTextViewText(R.id.widget_secondary,c.getString(R.string.widget_end_compact))
        views.setOnClickPendingIntent(R.id.widget_secondary,command(context,id,WidgetAction.END,state.token))
        views.applyLook(c,if(today!=null) WidgetShape.TODAY else if(wide) WidgetShape.WIDE else WidgetShape.SQUARE,look,state,now,issue!=null,state.primary,primary)
        return views
    }
    private fun WidgetState.setupLabel(compact: Boolean)=when {
        access==WidgetAccess.MISSING -> R.string.widget_grant
        compact -> R.string.compact_setup
        else -> R.string.widget_setup
    }

    private fun WidgetState.problem(compact: Boolean): Int?=when {
        access==WidgetAccess.MISSING -> R.string.widget_missing
        access==WidgetAccess.DISCONNECTED -> R.string.widget_lost
        !ready -> if(compact) R.string.widget_config else R.string.widget_setup_hint
        else -> widgetIssue(lastState,compact)
    }

    private fun bindStatus(context: Context,views: RemoteViews,state: WidgetState,status: Int,problem: Int?) {
        val setup=state.access!=WidgetAccess.CONNECTED || !state.ready
        val page=when { setup -> 2; problem!=null -> 1; else -> 0 }
        views.setTextViewText(R.id.widget_status,context.getString(status))
        views.setOnClickPendingIntent(R.id.widget_status,open(context,page))
        // Let the launcher resolve night resources in System mode, including after a theme change.
        val mode=Appearance.mode(context)
        val color=when {
            problem==null -> when(mode) {
                AppearanceMode.LIGHT -> R.color.sb_light_secondary
                AppearanceMode.DARK -> R.color.sb_dark_secondary
                AppearanceMode.SYSTEM -> R.color.sb_secondary
            }
            !setup && state.lastState=="WAITING_RETRY" -> when(mode) {
                AppearanceMode.LIGHT -> R.color.sb_light_waiting
                AppearanceMode.DARK -> R.color.sb_dark_waiting
                AppearanceMode.SYSTEM -> R.color.sb_waiting
            }
            else -> when(mode) {
                AppearanceMode.LIGHT -> R.color.sb_light_error
                AppearanceMode.DARK -> R.color.sb_dark_error
                AppearanceMode.SYSTEM -> R.color.sb_error
            }
        }
        if(Build.VERSION.SDK_INT>=31) views.setColor(R.id.widget_status,"setTextColor",color)
        else views.setTextColor(R.id.widget_status,context.getColor(color))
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

    fun renderCompact(context: Context,id: Int,state: WidgetState,now: Long=System.currentTimeMillis(),layout: Int=compactLayout(context),look: WidgetLook=WidgetLook.read(context,id)): RemoteViews {
        val c=LocaleHelper.wrap(context)
        val views=RemoteViews(context.packageName,layout)
        bindCountdown(context,views,state,now)
        // One full-size button fits two cells. Ending remains available even if setup changed.
        val action=if(state.timerState=="RUNNING") WidgetAction.END else state.primary
        val label=when(action) {
            WidgetAction.START -> R.string.widget_start
            WidgetAction.RESUME -> R.string.quick_resume
            WidgetAction.END -> R.string.compact_end
            else -> state.setupLabel(true)
        }
        views.setTextViewText(R.id.widget_primary,c.getString(label))
        views.setOnClickPendingIntent(R.id.widget_primary,if(action==WidgetAction.SETUP) open(context,2) else command(context,id,action,state.token,if(state.active) "" else state.preset?.actionKey.orEmpty()))
        val issue=state.problem(true)
        val status=issue ?: when {
            state.busy -> R.string.widget_analyzing
            state.timerState=="PAUSED" -> R.string.widget_paused
            else -> if(state.loop) R.string.widget_loop else R.string.widget_single
        }
        val custom=state.preset?.takeIf { state.ready && issue==null && !state.busy && state.timerState!="PAUSED" }
        bindStatus(c,views,state,status,issue)
        if(custom!=null) views.setTextViewText(R.id.widget_status,custom.title(c))
        views.applyLook(c,WidgetShape.COMPACT,look,state,now,issue!=null,action,if(action==WidgetAction.END) R.string.widget_end else label)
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
                    check: (DeliveryTarget)->Boolean={ ready(context,it) },animate: Boolean=false,look: WidgetLook=WidgetLook.read(context,id)): RemoteViews {
        val c=LocaleHelper.wrap(context)
        val views=RemoteViews(context.packageName,layout(context))
        val slotsReady=plans.mapValues { check(it.value.target) }
        val available=state.access!=WidgetAccess.MISSING && (state.ready || slotsReady.values.any { it })
        // The live controls always win. Losing access or switching off AI must not hide Pause.
        val child=when { state.active -> 1; available -> 0; else -> 2 }
        if(animate) views.setDisplayedChild(R.id.widget_root,child)
        else {
            views.setViewVisibility(R.id.widget_quick_presets,if(child==0) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_quick_active,if(child==1) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_quick_setup,if(child==2) View.VISIBLE else View.GONE)
        }
        val problem=state.problem(true)
        bindStatus(c,views,state,problem ?: R.string.widget_focusing,problem)
        views.setViewVisibility(R.id.widget_status,if(problem!=null) View.VISIBLE else View.GONE)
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
        views.setTextViewText(R.id.widget_quick_setup,c.getString(
            if(state.access==WidgetAccess.MISSING) R.string.widget_grant_detail else R.string.quick_setup))
        views.setOnClickPendingIntent(R.id.widget_quick_setup,open(context,2))
        views.applyLook(c,WidgetShape.QUICK,look,state,now,problem!=null,if(paused) WidgetAction.RESUME else WidgetAction.PAUSE,
            if(paused) R.string.quick_resume else R.string.quick_pause)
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
        appWidgetIds.forEach { WidgetLook.reset(context,it) }
        FocusWidgets.refresh(context)
    }
    override fun onAppWidgetOptionsChanged(context: Context,manager: AppWidgetManager,id: Int,options: Bundle) { FocusWidgets.refresh(context) }
}
class FocusTodayWidget : FocusWidgetProvider()
class FocusWideWidget : FocusWidgetProvider()
class FocusSquareWidget : FocusWidgetProvider()
class FocusQuickWidget : FocusWidgetProvider()
class FocusCompactWidget : FocusWidgetProvider()

class WidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        // Timestamp before queuing so a slow launcher refresh cannot turn a double tap into two actions.
        val receivedAt=SystemClock.elapsedRealtime()
        val action=if(intent.action==FocusWidgets.COMMAND_ACTION)
            WidgetAction.entries.firstOrNull { it.name==intent.getStringExtra("widget_action") } ?: return else null
        if(action==null && intent.action !in setOf(Intent.ACTION_TIME_CHANGED,Intent.ACTION_TIMEZONE_CHANGED,Intent.ACTION_LOCALE_CHANGED,Intent.ACTION_MY_PACKAGE_REPLACED)) return
        val result=goAsync()
        FocusWidgets.execute {
            try {
                if(action!=null) FocusWidgets.perform(context,action,intent.getLongExtra("widget_token",-1),
                    intent.getIntExtra("widget_id",0),intent.getStringExtra("preset_key").orEmpty(),receivedAt)
                else TimerEngine.restore(context,zoneChanged=intent.action==Intent.ACTION_TIMEZONE_CHANGED)
            } finally { result.finish() }
        }
    }
}
