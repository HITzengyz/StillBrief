package com.focusinbox.app

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.AssetManager
import android.Manifest
import android.content.pm.PackageManager
import android.app.AlertDialog
import android.app.ActivityManager
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import android.content.Intent
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings as AndroidSettings
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ImageSpan
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    internal lateinit var content: LinearLayout
    internal lateinit var settings: Settings
    private val handler=Handler(Looper.getMainLooper())
    internal val planner = PlannerScreen()
    private var page=0
    private var resumed=false
    private var uiResources: Resources?=null
    private var appliedLanguage: UiLanguage?=null
    private var appliedNight=false
    internal var uiGeneration=0
    private var pageScroll: ScrollView?=null
    private val scrollPositions=mutableMapOf<Int,Int>()
    internal val settingsPickers=mutableListOf<Spinner>()
    private val dialogs=mutableSetOf<Dialog>()
    override fun getResources(): Resources = uiResources ?: super.getResources()
    override fun getAssets(): AssetManager = uiResources?.assets ?: super.getAssets()
    private lateinit var pageHost: GlassPageHost
    internal lateinit var pageActions: LinearLayout
    private lateinit var pageTransition: PageTransition
    private lateinit var navigation: FocusNavigation
    internal lateinit var headerActions: LinearLayout
    private var focusProgress: FocusProgressView?=null
    private var focusAlerts: LinearLayout?=null
    private var issueSlot: LinearLayout?=null
    private val shortHeader get()=settings.language==UiLanguage.ENGLISH &&
        resources.configuration.run { screenWidthDp<370*fontScale }
    private var historyTab=0
    private var clock: CountdownTextView?=null
    private var resumeNote:Button?=null
    private var status: TextView?=null
    private var roundNote: TextView?=null
    private var dialHint: TextView?=null
    private var detailButton: Button?=null
    private var roundDetails: LinearLayout?=null
    private var expandedRound: Long?=null
    private var pending: TextView?=null
    private var nextCheck: TextView?=null
    private var lastSummary: TextView?=null
    private var startButton: Button?=null
    private var pauseButton: Button?=null
    private var dimButton: Button?=null
    private var dimFocus: DimFocusDialog?=null
    private var restButton: Button?=null
    private var analyzeButton: Button?=null
    private var plansButton: Button?=null
    private var activePlan: TextView?=null
    private var watchButton: Button?=null
    private var modeButton: Button?=null
    private var noticeDialog: AlertDialog?=null
    private var durationSheet: DurationPicker?=null
    internal var localStatusView: TextView?=null
    internal var apiKeyField: ApiKeyField?=null
    internal var draft=SettingsDraft()
    internal var captureForm: (() -> Unit)?=null
    internal var activeCheck: Thread?=null
    private lateinit var pageTitle: TextView
    private var lastCheck: Button?=null
    internal fun tr(id: Int,vararg args: Any): String = getString(id,*args)
    override fun attachBaseContext(base: Context) { super.attachBaseContext(LocaleHelper.wrap(base)) }
    override fun onRetainNonConfigurationInstance(): Any {
        rememberScroll()
        captureForm?.invoke()
        return RetainedScreen(page,draft,
            scrollPositions.toMap(),dimFocus?.session)
    }
    internal var syncRevision=0L
    private var nextPlanCheck=0L
    private var shownConnection=false
    private var inboxRevision=0L
    private val tick=object: Runnable {
        override fun run() {
            if(AgendaAlarm.edge in 1..System.currentTimeMillis()) TimerEngine.agendaChanged(this@MainActivity)
            if(android.os.SystemClock.elapsedRealtime()>=nextPlanCheck) {
                nextPlanCheck=android.os.SystemClock.elapsedRealtime()+120000L
                if(settings.paired) PlanSync.push(this@MainActivity)
            }
            if(page==SYNC_PAGE && dialogs.isEmpty() && syncRevision!=PlanSync.revision.get()) show(page)
            if(page==0) update()
            if((page==TODAY_PAGE || page==0) && dialogs.isEmpty()) planner.tick?.invoke()
            if(page>0 && activeCheck==null && dialogs.isEmpty()) {
                val listenerChanged=shownConnection!=InboxListener.connected && page in listOf(2,4,CHECK_PAGE)
                val resultChanged=inboxRevision!=Store.revision && page in listOf(1,2,CHECK_PAGE)
                if(listenerChanged || resultChanged) show(page)
            }
            handler.postDelayed(this,1000)
        }
    }
    internal val palette get()=Palette(this)
    internal val ink get()=palette.text
    internal val accent get()=palette.accent
    internal fun dp(n: Int)=(n*resources.displayMetrics.density).toInt()
    override fun onCreate(savedInstanceState: Bundle?) {
        settings=Settings(this)
        appliedLanguage=LocaleHelper.current(this)
        updateResources(appliedLanguage!!,baseContext.resources.configuration)
        super.onCreate(savedInstanceState)
        applyWindowColors()
        window.decorView.setOnApplyWindowInsetsListener { v,insets ->
            if(android.os.Build.VERSION.SDK_INT>=30) { val bars=insets.getInsets(WindowInsets.Type.systemBars()); v.setPadding(bars.left,bars.top,bars.right,bars.bottom) }
            else { @Suppress("DEPRECATION") v.setPadding(insets.systemWindowInsetLeft,insets.systemWindowInsetTop,insets.systemWindowInsetRight,insets.systemWindowInsetBottom) }
            insets
        }
        val retained=lastNonConfigurationInstance as? RetainedScreen
        draft=retained?.draft ?: SettingsDraft()
        scrollPositions.putAll(retained?.scrollPositions ?: emptyMap())
        createChrome()
        show(retained?.page ?: 0)
        retained?.dimSession?.let { showDimFocus(it) }
        handleNotificationIntent(intent)
    }
    override fun onResume() {
        super.onResume()
        DesktopLink.refresh(this,visible=true)
        resumed=true
        nextPlanCheck=0L
        applyWindowColors()
        getSystemService(ActivityManager::class.java).appTasks.forEach { it.setExcludeFromRecents(settings.hideRecents) }
        if(page==SYNC_PAGE || page==4 || page==5 || page==2 || ((page==CHECK_PAGE || page==DELIVERY_PAGE) && activeCheck==null)) show(page)
        if(localStatusView!=null && page!=5 && (page!=0 || localStatusView?.tag==true)) refreshLocalStatus()
        if(page==0) update(animateClock=false)
        if(Store(this).use { it.hasTask() }) {
            plannerRevision.incrementAndGet()
            FocusWidgets.refresh(this)
        }
        handler.removeCallbacks(tick); handler.post(tick)
    }
    override fun onPause() {
        DesktopLink.refresh(this,visible=false)
        dimFocus?.releaseScreen()
        navigation.settle(); focusProgress?.settle()
        UiMotion.revealActions(headerActions,false); UiMotion.revealActions(pageActions,false)
        clock?.settle(); apiKeyField?.conceal(); resumed=false; handler.removeCallbacks(tick)
        UiMotion.settle(content); pageTransition.finish(); FocusWidgets.refresh(this); super.onPause()
    }
    override fun onStop() {
        if(!isChangingConfigurations) dimFocus?.dismiss()
        super.onStop()
    }
    override fun onDestroy() { activeCheck?.interrupt(); activeCheck=null; handler.removeCallbacks(tick); pageTransition.clear(); clearPickers(); dimFocus?.dismiss(); dismissPageDialogs(); captureForm=null; super.onDestroy() }
    internal fun label(text: String,size: Float=15f,bold: Boolean=false,parent: LinearLayout=content): TextView = TextView(this).also {
        it.text=text; it.textSize=size; it.setTextColor(if(size<=13f) palette.secondary else ink); it.setPadding(0,dp(6),0,dp(6)); UiStyle.text(it,if(bold) 600 else 400); parent.addView(it)
    }
    internal fun button(text: String,parent: LinearLayout=content,primary: Boolean=false,action: ()->Unit): Button = Button(this).also {
        it.text=text; it.isAllCaps=false; it.textSize=15f; UiStyle.text(it,500); it.setTextColor(if(primary) palette.onAccent else accent)
        UiMotion.press(it); it.elevation=0f; it.minimumHeight=dp(54); it.setPadding(dp(12),dp(10),dp(12),dp(10))
        it.background=if(primary) UiStyle.primary(this) else {
            val shape=GradientDrawable().apply { setColor(palette.control); cornerRadius=dp(14).toFloat() }
            android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(palette.ripple),shape,null)
        }
        parent.addView(it,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(5) }); it.setOnClickListener { action() }
    }
    internal fun card(parent: LinearLayout=content): LinearLayout = LinearLayout(this).also {
        it.orientation=LinearLayout.VERTICAL; it.setPadding(dp(18),dp(14),dp(18),dp(14))
        it.background=GradientDrawable().apply { setColor(palette.surface); cornerRadius=dp(20).toFloat() }
        parent.addView(it,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(14); bottomMargin=dp(6) })
    }
    private fun createChrome() {
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setBackgroundColor(palette.background) }
        val top=LinearLayout(this).apply {
            id=R.id.page_header; setPadding(dp(20),dp(8),dp(16),dp(4))
            gravity=Gravity.CENTER_VERTICAL; minimumHeight=dp(64)
        }
        pageTitle=label(tr(R.string.app_name),22f,true,top).apply {
            setCompoundDrawablesRelative(UiSymbols.drawable(this@MainActivity,"mark",accent,28),null,null,null)
            compoundDrawablePadding=dp(9)
            layoutParams=LinearLayout.LayoutParams(0,-2,1f)
        }
        headerActions=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
        top.addView(headerActions,LinearLayout.LayoutParams(-2,-2))
        root.addView(top)
        pageHost=GlassPageHost(this).apply { id=R.id.page_host }
        root.addView(pageHost.withDock(),LinearLayout.LayoutParams(-1,0,1f))
        pageActions=pageHost.actions
        navigation=pageHost.bar.apply { onTab=::show }
        pageTransition=PageTransition(pageHost)
        setContentView(root)
    }
    internal fun show(which: Int) = show(which,false)
    internal fun show(which: Int,resetScroll: Boolean) {
        // A system theme change rebuilds the focus page underneath the dim window.
        if(which!=0) dimFocus?.dismiss()
        dimButton=null
        val previous=page
        planner.tick=null
        shownConnection=InboxListener.connected
        inboxRevision=Store.revision
        activeCheck?.interrupt(); activeCheck=null
        if(which<=2) {
            draft.returnTo=2
            draft.enableOnSave=false
        } else if(which!=previous && previous in listOf(0,1,CHECK_PAGE)) draft.returnTo=previous
        if(which==PRESETS_PAGE && previous in 0..2) draft.presetOrigin=previous
        if(::content.isInitialized) UiMotion.settle(content)
        rememberScroll(); clock?.settle(); apiKeyField?.conceal(); apiKeyField=null; clearPickers(); uiGeneration++
        captureForm?.invoke()
        captureForm=null; localStatusView=null
        pageActions.removeAllViews(); pageActions.visibility=View.GONE
        if(which!=WATCH_PAGE) draft.watch=null
        watchButton=null; plansButton=null; activePlan=null
        dialHint=null; detailButton=null; roundDetails=null; expandedRound=null
        page=which; lastCheck=null; nextCheck=null; lastSummary=null; focusProgress=null; focusAlerts=null; issueSlot=null; clock=null; resumeNote=null; status=null; roundNote=null; pending=null; startButton=null; pauseButton=null; restButton=null; analyzeButton=null; modeButton=null
        val scroll=pageHost.newScroll(); pageScroll=scroll
        val generation=uiGeneration
        val restoreY=if(resetScroll) 0 else scrollPositions[which] ?: 0
        if(restoreY>0) scroll.addOnLayoutChangeListener(object: View.OnLayoutChangeListener {
            override fun onLayoutChange(view: View,l: Int,t: Int,r: Int,b: Int,oldL: Int,oldT: Int,oldR: Int,oldB: Int) {
                scroll.removeOnLayoutChangeListener(this)
                if(generation==uiGeneration && pageScroll===scroll) scroll.scrollTo(0,restoreY)
            }
        })
        content=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(4),dp(20),dp(24)) }
        scroll.addView(content)
        headerActions.removeAllViews()
        val rootPage=which<=2
        navigation.visibility=if(rootPage) View.VISIBLE else View.GONE
        pageActions.setPadding(dp(20),0,dp(20),dp(if(rootPage) 4 else 16))
        navigation.select(which.coerceAtMost(2)-TODAY_PAGE,resumed && rootPage)
        if(which<=2) pageTitle.apply {
            text=tr(when(which) { TODAY_PAGE -> R.string.nav_today; 1 -> R.string.nav_notices; 2 -> R.string.nav_settings; else -> R.string.app_name })
            setCompoundDrawablesRelative(if(which==0 && !shortHeader) UiSymbols.drawable(this@MainActivity,"mark",accent,28) else null,null,null,null)
            setOnClickListener(null); isClickable=false; contentDescription=null
        }
        when(which) {
            TODAY_PAGE -> plannerPage()
            0 -> home()
            1 -> history()
            2 -> preferences()
            3 -> filtersPage()
            4 -> backgroundPage()
            5 -> localNotificationPage()
            AI_PAGE -> aiPage()
            DELIVERY_PAGE -> deliveryPage()
            CHECK_PAGE -> diagnosticsPage()
            DATA_PAGE -> dataPage()
            ABOUT_PAGE -> aboutPage()
            DIM_PAGE -> dimPage()
            WATCH_PAGE -> watchPage()
            PRESETS_PAGE -> presetsPage()
            WIDGET_PAGE -> widgetPage()
            REVIEW_PAGE -> reviewPage()
            URGENT_PAGE -> urgentPage()
            SYNC_PAGE -> syncPage()
        }
        val changing=resumed && previous!=which
        val direction=when {
            which<previous -> PageTransition.Direction.BACK
            which>previous -> PageTransition.Direction.FORWARD
            else -> PageTransition.Direction.NONE
        }
        pageTransition.replace(scroll,changing,direction)
        UiMotion.revealActions(headerActions,changing)
        UiMotion.revealActions(pageActions,changing)
    }
    internal fun row(parent: LinearLayout=content): LinearLayout = LinearLayout(this).also {
        it.gravity=Gravity.CENTER_VERTICAL; parent.addView(it,LinearLayout.LayoutParams(-1,-2))
    }
    internal fun quietAction(text: String,parent: LinearLayout=content,icon: String="chevron",tint: Int=accent,action: ()->Unit): Button = button(text,parent,action=action).apply {
        minimumHeight=dp(48); gravity=Gravity.CENTER_VERTICAL or Gravity.START; setTextColor(tint)
        setCompoundDrawablesWithIntrinsicBounds(null,null,UiSymbols.drawable(this@MainActivity,icon,tint,18),null)
        background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(palette.ripple),android.graphics.drawable.ColorDrawable(Color.TRANSPARENT),null)
    }
    internal fun availabilityColor(available: Boolean?)=when(available) { true -> palette.success; false -> palette.error; null -> palette.secondary }
    private fun batchStateColor(state: String)=when(state) {
        "DONE","EMPTY" -> palette.success
        "FAILED","SEND_FAILED","UNCERTAIN" -> palette.error
        "WAITING_RETRY" -> palette.waiting
        else -> palette.secondary
    }
    private fun coloredStatus(prefix: String,value: String,color: Int): CharSequence = android.text.SpannableStringBuilder(prefix).append(
        value,android.text.style.ForegroundColorSpan(color),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    internal fun statusLine(title: Int,value: String,available: Boolean?,parent: LinearLayout) {
        label("",14f,parent=parent).text=coloredStatus(tr(R.string.status_prefix,tr(title)),value,availabilityColor(available))
    }
    internal fun divider(parent: LinearLayout=content,space: Int=8) {
        parent.addView(View(this).apply { setBackgroundColor(palette.outline); alpha=0.65f; importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },
            LinearLayout.LayoutParams(-1,dp(1).coerceAtLeast(1)).apply { topMargin=dp(space); bottomMargin=dp(space) })
    }
    internal fun subpage(title: String) {
        pageTitle.apply {
            text=title; minimumHeight=dp(48)
            setCompoundDrawablesRelative(UiSymbols.drawable(this@MainActivity,"back",ink,22),null,null,null)
            contentDescription=tr(R.string.design_back)+" · "+title
            setOnClickListener { closePage() }
        }
    }
    internal fun closePage() {
        val origin=if(page==PRESETS_PAGE) draft.presetOrigin else draft.returnTo
        draft.returnTo=2
        draft.enableOnSave=false
        show(origin)
    }
    private fun home() {
        watchButton=quietAction(tr(R.string.watch_title),headerActions,"") { show(WATCH_PAGE) }.apply {
            id=R.id.focus_watch
            minWidth=dp(48); textSize=14f; gravity=Gravity.CENTER
            setPadding(dp(9),0,dp(9),0); setCompoundDrawables(null,null,null,null)
            layoutParams=LinearLayout.LayoutParams(-2,dp(48))
        }
        headerActions.addView(View(this).apply {
            setBackgroundColor(palette.outline); importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(1).coerceAtLeast(1),dp(16)))

        modeButton=quietAction("",headerActions,"down") { chooseFocusMode() }.apply {
            id=R.id.focus_mode_menu; textSize=14f; layoutParams=LinearLayout.LayoutParams(-2,-2)
            compoundDrawablePadding=dp(6); gravity=Gravity.CENTER
            setPadding(dp(13),0,dp(7),0); minWidth=0
        }
        issueSlot=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; content.addView(this) }
        activeTaskStrip()
        val dial=FrameLayout(this)
        // Short displays need the main action above the dock, including with a pending failure.
        val dialHeight=(resources.configuration.screenHeightDp-398).coerceIn(172,302)
        val compactDial=dialHeight<252
        content.addView(dial,LinearLayout.LayoutParams(-1,dp(dialHeight)).apply {
            topMargin=dp(when { compactDial -> 0; dialHeight<302 -> 4; else -> 12 })
        })
        focusProgress=FocusProgressView(this).also { dial.addView(it,FrameLayout.LayoutParams(-1,-1)) }
        val center=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(dp(32),0,dp(32),0) }
        dial.addView(center,FrameLayout.LayoutParams(-1,-1))
        status=label("",14f,parent=center).apply {
            id=R.id.round_progress; gravity=Gravity.CENTER; setTextColor(palette.secondary)
            layoutParams=LinearLayout.LayoutParams(dp((dialHeight/2).coerceAtLeast(115)),dp(if(compactDial) 30 else 48)); maxLines=1
            setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        clock=CountdownTextView(this).apply {
            textSize=65f; setTextColor(ink); setPadding(0,0,0,0); UiStyle.text(this,550,numbers=true)
            id=R.id.focus_clock; fontFeatureSettings="'tnum'"; gravity=Gravity.CENTER; maxLines=1
            setAutoSizeTextTypeUniformWithConfiguration(24,66,2,android.util.TypedValue.COMPLEX_UNIT_SP)
            contentDescription=tr(R.string.timer_adjust_description); setOnClickListener { editDuration() }
        }
        center.addView(clock,LinearLayout.LayoutParams(dp(minOf(208,dialHeight-62)),if(compactDial) dp(minOf(58,dialHeight-124)) else -2))
        dialHint=label(tr(R.string.design_tap_duration),13f,parent=center).apply {
            id=R.id.focus_check_at; maxLines=1
            setAutoSizeTextTypeUniformWithConfiguration(10,if(compactDial) 11 else 13,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            layoutParams=LinearLayout.LayoutParams(-2,-2)
            gravity=Gravity.CENTER; setTextColor(accent); minimumHeight=dp(if(compactDial) 36 else 48)
            if(compactDial) textSize=11f
            setCompoundDrawablesRelative(UiSymbols.drawable(this@MainActivity,"edit",accent,15),null,null,null)
            compoundDrawablePadding=dp(5); setOnClickListener { editDuration() }
        }
        val hintSlot=FrameLayout(this)
        content.addView(hintSlot,LinearLayout.LayoutParams(-1,dp(48)))
        val hintContent=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER }
        hintSlot.addView(hintContent,FrameLayout.LayoutParams(-1,-1))
        val shortcuts=row(hintContent).apply { gravity=Gravity.CENTER; isBaselineAligned=false }
        plansButton=quietAction(tr(R.string.preset_title),shortcuts,"chevron",palette.secondary) { show(PRESETS_PAGE) }.apply {
            id=R.id.focus_presets; textSize=14f; minWidth=0; compoundDrawablePadding=dp(4)
            layoutParams=LinearLayout.LayoutParams(-2,dp(48)); gravity=Gravity.CENTER
            setPadding(dp(14),0,dp(8),0)
        }
        shortcuts.addView(View(this).apply { setBackgroundColor(palette.outline) },
            LinearLayout.LayoutParams(dp(1).coerceAtLeast(1),dp(15)).apply { marginStart=dp(5); marginEnd=dp(5) })
        quietAction(tr(R.string.review_today),shortcuts,"chevron",palette.secondary) { openReview() }.apply {
            id=R.id.today_review; textSize=14f; minWidth=0; compoundDrawablePadding=dp(4)
            layoutParams=LinearLayout.LayoutParams(-2,dp(48)); gravity=Gravity.CENTER
            setPadding(dp(14),0,dp(8),0)
        }
        roundNote=label("",14f,parent=hintContent).apply {
            id=R.id.round_note; gravity=Gravity.CENTER; setTextColor(palette.secondary)
            setPadding(0,0,0,dp(5)); maxLines=1
            layoutParams=LinearLayout.LayoutParams(-1,dp(32))
            setAutoSizeTextTypeUniformWithConfiguration(10,15,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        val primary=row().apply { isBaselineAligned=false; gravity=Gravity.TOP; setPadding(0,if(compactDial) 0 else dp(5),0,0) }
        fun changeTimer(action: ()->Unit) {
            action()
            // The primary buttons exchange places in the same slot. Only the rows below need to move.
            UiMotion.changeLayout(content,fixed=primary) { update(animateClock=false) }
            focusProgress?.respond()
        }
        startButton=button(tr(R.string.timer_start),primary,primary=true) { changeTimer { TimerEngine.start(this,expectedToken=startButton?.tag as? Long) } }
        pauseButton=button(tr(R.string.timer_pause),primary,primary=true) { changeTimer { TimerEngine.pause(this) } }
        for (action in listOf(startButton,pauseButton)) action?.apply {
            layoutParams=LinearLayout.LayoutParams(0,-1,1.22f)
            textSize=16f; minimumHeight=dp(56); UiStyle.text(this,600)
            background=UiStyle.primary(this@MainActivity,28)
        }
        dimButton=button(tr(R.string.dim_start),primary) {
            if(startButton?.visibility==View.VISIBLE) TimerEngine.start(this,expectedToken=startButton?.tag as? Long)
            val timer=Store(this).use { it.timer() }
            if(timer.state=="RUNNING" && dimFocus==null) showDimFocus(DimFocusDialog.Session(timer.roundId).apply { hidden=settings.dimBlack })
            update(animateClock=false)
        }.apply {
            id=R.id.dim_focus
            layoutParams=LinearLayout.LayoutParams(0,-1,1f).apply { marginStart=dp(10) }
            minimumHeight=dp(56); setPadding(dp(5),dp(10),dp(5),dp(10))
            if(resources.configuration.run { screenWidthDp-54 < 280*fontScale }) textSize=13f
            background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(palette.ripple),
                GradientDrawable().apply { setColor(palette.selected); cornerRadius=dp(28).toFloat() },null)
        }
        detailButton=quietAction("",icon="down",tint=palette.secondary) {
            val current=Store(this).use { it.timer() }
            expandedRound=if(expandedRound==current.roundId) null else current.roundId
            UiMotion.changeLayout(content,fixed=primary) { update(animateClock=false) }
        }.apply {
            id=R.id.focus_details_toggle; textSize=14f; gravity=Gravity.CENTER
            compoundDrawablePadding=dp(6); setPadding(dp(10),dp(6),dp(10),dp(6))
            layoutParams=LinearLayout.LayoutParams(-2,-2).apply { gravity=Gravity.CENTER_HORIZONTAL; topMargin=dp(5) }
        }
        restButton=quietAction(tr(R.string.design_end),icon="") { changeTimer { TimerEngine.rest(this) }; toast(tr(R.string.batch_started)) }.apply {
            id=R.id.focus_stop; gravity=Gravity.CENTER; setTextColor(palette.secondary); contentDescription=tr(R.string.timer_rest)
            setCompoundDrawables(null,null,null,null)
        }
        resumeNote=quietAction("",icon="edit") {}.apply {
            id=R.id.resume_note;visibility=View.GONE;textSize=14f;maxLines=2
        }
        val info=card().apply { id=R.id.focus_details; roundDetails=this }
        val stats=row(info).apply { isBaselineAligned=false }
        fun statistic(title: Int,weight: Float): TextView {
            val column=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            stats.addView(column,LinearLayout.LayoutParams(0,-2,weight))
            label(tr(title),13f,parent=column).setPadding(0,0,0,dp(3))
            return label("",21f,true,column).apply {
                UiStyle.text(this,500,numbers=true); setPadding(0,0,0,0); maxLines=1
                setAutoSizeTextTypeUniformWithConfiguration(12,21,1,android.util.TypedValue.COMPLEX_UNIT_SP)
            }
        }
        // Leave space for a localized 12-hour time when the display is narrow or type is enlarged.
        val stackAction=resources.configuration.run { screenWidthDp-76 < 284*fontScale }
        pending=statistic(R.string.design_round_notices,0.82f)
        nextCheck=statistic(R.string.design_next_check_label,1.12f)
        analyzeButton=quietAction(tr(R.string.design_analyze),if(stackAction) info else stats,"arrow") {
            changeTimer { BatchEngine.trigger(this) }; toast(tr(R.string.analysis_started))
        }.apply {
            if(!stackAction) layoutParams=LinearLayout.LayoutParams(0,-2,1.05f)
            minWidth=0; setPadding(0,0,0,0)
            gravity=Gravity.CENTER_VERTICAL or (if(stackAction) Gravity.START else Gravity.END)
            compoundDrawablePadding=dp(4); textSize=14f; contentDescription=tr(R.string.analyze_now)
        }
        activePlan=label("",13f,parent=info).apply { id=R.id.active_preset; setPadding(0,dp(6),0,0) }
        val summary=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(4),dp(9),dp(4),0) }
        content.addView(summary)
        lastCheck=quietAction(tr(R.string.prefs_last_label),summary) { openSummaries() }.apply { layoutParams=LinearLayout.LayoutParams(-1,-2); setPadding(0,0,0,0); setTextColor(palette.secondary); textSize=13f }
        lastSummary=label("",16f,parent=summary).apply { id=R.id.focus_last_summary; setPadding(0,0,0,dp(8)); setLineSpacing(dp(3).toFloat(),1f) }
        focusAlerts=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }; content.addView(focusAlerts)
        localStatusView=label("",14f).apply { visibility=View.GONE }
        update()
    }
    private fun showDimFocus(session: DimFocusDialog.Session) {
        val dialog=DimFocusDialog(this,session)
        dimFocus=dialog
        dialog.setOnDismissListener {
            if(dimFocus===dialog) {
                dimFocus=null
                if(resumed && page==0) update(animateClock=false)
            }
        }
        dialog.show()
    }
    private fun updateDimButton(state: String) {
        val button=dimButton ?: return
        if(button.tag==state) return
        button.tag=state
        val label=tr(when(state) {
            "RUNNING" -> R.string.dim_enter
            "PAUSED" -> R.string.dim_resume
            else -> R.string.dim_start
        })
        button.contentDescription=label
        val moon=UiSymbols.drawable(this,"moon",accent,18)
        val alignment=if(Build.VERSION.SDK_INT>=29) ImageSpan.ALIGN_CENTER else ImageSpan.ALIGN_BOTTOM
        button.text=SpannableString("\uFFFC\u2002$label").apply {
            setSpan(ImageSpan(moon,alignment),0,1,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    private fun chooseFocusMode() {
        val timer=Store(this).use { it.timer() }
        val minutes=if(timer.state=="IDLE") settings.minutes else (timer.interval/60_000).toInt()
        val selected=if(timer.state=="IDLE") settings.focusMode else timer.mode
        val limit=if(timer.state=="IDLE") settings.focusLimit else timer.remainingLimit()
        FocusModePicker(this,selected,minutes,limit,
            editLimit={ chooseLimit(limit) { TimerEngine.setMode(this,FocusMode.LOOP,it); update() } },
            daily={ show(PRESETS_PAGE); editPreset(null,daily=true) }) { mode -> TimerEngine.setMode(this,mode); update() }.also { dialog ->
            dialogs.add(dialog); dialog.setOnDismissListener { dialogs.remove(dialog) }; dialog.show()
        }
    }
    private fun editDuration() {
        val t=Store(this).use { it.timer() }
        if(t.state in setOf("RUNNING","PAUSED")) {
            alert().setTitle(tr(R.string.duration_title))
                .setItems(arrayOf(tr(R.string.duration_next_only),tr(R.string.duration_current,tr(if(t.state=="RUNNING") R.string.running_word else R.string.paused_word)))) { _,which -> durationPicker(which==1) }.show()
        } else durationPicker(false)
    }
    private fun durationPicker(current: Boolean) {
        val initial=if(current) {
            val timer=Store(this).use { it.timer() }
            DurationGeometry.remainingMinutes(if(timer.state=="RUNNING") timer.end-System.currentTimeMillis() else timer.remaining)
        } else settings.minutes
        durationSheet?.dismiss()
        durationSheet=DurationPicker(this,initial,tr(if(current) R.string.duration_remaining_title else R.string.duration_default_title)) { minutes -> applyDuration(minutes,current) }
        durationSheet?.show()
    }
    private fun applyDuration(minutes: Int,current: Boolean) {
        if(current) toast(if(TimerEngine.adjustRemaining(this,minutes)) tr(R.string.duration_changed) else tr(R.string.duration_finished))
        else { settings.minutes=minutes; FocusWidgets.refresh(this); toast(tr(R.string.duration_default_saved,minutes)) }
        update(animateClock=false)
        focusProgress?.respond()
    }
    private fun update(animateClock: Boolean=resumed) {
        Store(this).use { db ->
            var t=db.timer()
            if(t.due(System.currentTimeMillis())) { TimerEngine.finish(this,t.token); t=db.timer() }
            dimFocus?.takeIf { it.isShowing }?.let { if(resumed) it.render(t,db); return }
            val millis=when(t.state) { "RUNNING" -> (t.end-System.currentTimeMillis()).coerceAtLeast(0); "PAUSED" -> t.remaining; else -> settings.minutes*60_000L }
            val mode=if(t.state=="IDLE") settings.focusMode else t.mode
            watchButton?.apply {
                val watch=db.focusWatch()
                val state=watch to t.state
                if(tag!=state) {
                    tag=state
                    text=tr(when {
                        watch==null -> R.string.watch_title
                        t.state=="IDLE" -> R.string.watch_saved
                        else -> R.string.watch_active
                    })
                    contentDescription=watch?.let { "$text · "+matchText(it.match) } ?: text
                    setTextColor(if(watch!=null) accent else palette.secondary)
                    UiStyle.text(this,if(watch==null) 400 else 600)
                }
            }
            modeButton?.apply {
                val name=tr(if(mode==FocusMode.LOOP) R.string.focus_mode_loop else R.string.focus_mode_single)
                text=if(mode==FocusMode.LOOP && shortHeader) tr(R.string.focus_loop_short) else name
                contentDescription=tr(R.string.focus_mode_menu_description,name)
            }
            val count=db.pendingCount()
            analyzeButton?.apply { isEnabled=t.state!="IDLE" && count>0; alpha=if(isEnabled) 1f else 0.45f }
            startButton?.apply { tag=t.token; visibility=if(t.state=="RUNNING") View.GONE else View.VISIBLE; text=if(t.state=="PAUSED") tr(R.string.timer_resume) else tr(R.string.timer_start) }
            pauseButton?.visibility=if(t.state=="RUNNING") View.VISIBLE else View.GONE
            updateDimButton(t.state)
            val running=t.state=="RUNNING"
            if(!running || expandedRound!=t.roundId) expandedRound=null
            val expanded=t.state=="PAUSED" || (running && expandedRound==t.roundId)
            resumeNote?.let { renderWorkNote(it,db,t,expanded) }
            roundDetails?.visibility=if(expanded) View.VISIBLE else View.GONE
            restButton?.visibility=if(expanded) View.VISIBLE else View.GONE
            val sec=(millis+999)/1000; clock?.apply { setCountdown("%02d:%02d".format(sec/60,sec%60),animateClock && t.state=="RUNNING"); contentDescription=text.toString()+" · "+tr(R.string.timer_adjust_description) }
            val loop=mode==FocusMode.LOOP
            status?.text=when(t.state) {
                "RUNNING" -> if(loop) t.roundProgress(resources) else tr(R.string.design_focusing)
                "PAUSED" -> if(loop) tr(R.string.round_paused,t.completedRounds+1) else tr(R.string.design_paused)
                else -> when {
                    loop && settings.focusLimit.limited -> settings.focusLimit.description(this)
                    loop && t.mode==FocusMode.LOOP && t.completedRounds>0 -> tr(R.string.round_last,t.completedRounds)
                    else -> tr(R.string.design_ready)
                }
            }
            (plansButton?.parent as? View)?.visibility=if(t.state=="IDLE") View.VISIBLE else View.GONE
            val plan=db.activePreset()
            val needsLocal=settings.enabled && (plan?.target ?: settings.destination)==DeliveryTarget.LOCAL
            localStatusView?.let {
                if(it.tag!=needsLocal) {
                    it.tag=needsLocal
                    if(needsLocal) refreshLocalStatus() else it.visibility=View.GONE
                }
            }
            activePlan?.apply {
                visibility=if(plan==null) View.GONE else View.VISIBLE
                if(plan!=null) text=tr(R.string.preset_active,plan.title(this@MainActivity),targetName(plan.target))
            }
            roundNote?.apply {
                visibility=if(t.state=="IDLE") View.GONE else View.VISIBLE
                if(visibility==View.VISIBLE) RoundNotes.bind(this,t)
            }
            val report=db.focusReport()
            val checked=report.latest
            val last=checked?.batch
            lastCheck?.text=if(checked!=null && (last==null || last.state in setOf("DONE","EMPTY","READY","SENDING","SEND_FAILED","UNCERTAIN"))) {
                val stamp=if(dayBucket(checked.at)==R.string.prefs_today) displayTime(checked.at) else briefTime(checked.at)
                tr(R.string.prefs_last_checked,stamp,checked.count)
            } else tr(R.string.prefs_last_label)
            focusProgress?.progress=if(t.state=="IDLE") 1f else (millis.toFloat()/t.interval.coerceAtLeast(1)).coerceIn(0f,1f)
            pending?.text=tr(R.string.design_notice_count,count)
            val checkTime=if(running) android.text.format.DateFormat.getTimeFormat(this).format(Date(t.end)) else "—"
            nextCheck?.text=checkTime
            dialHint?.apply {
                val hint=if(running) tr(R.string.focus_check_time,checkTime) else tr(R.string.design_tap_duration)
                if(text.toString()!=hint) {
                    text=hint
                    setCompoundDrawablesRelative(if(running) null else UiSymbols.drawable(this@MainActivity,"edit",accent,15),null,null,null)
                }
            }
            detailButton?.apply {
                visibility=if(running) View.VISIBLE else View.GONE
                val reassurance=when {
                    report.busy -> R.string.focus_check_busy
                    !InboxListener.connected || !settings.enabled -> null
                    report.status in setOf("EMPTY","NO_NEW") -> R.string.focus_check_clear
                    report.status=="DONE" -> R.string.focus_check_sent
                    else -> null
                }
                val caption=if(expanded) tr(R.string.focus_detail_hide) else
                    (reassurance?.let { tr(it)+" · " } ?: "")+tr(R.string.focus_detail_open)
                if(text.toString()!=caption) {
                    val end=caption.lastIndexOf(" · ")
                    text=if(end<0) caption else android.text.SpannableString(caption).apply {
                        setSpan(android.text.style.ForegroundColorSpan(accent),0,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    }
                    setCompoundDrawablesWithIntrinsicBounds(null,null,UiSymbols.drawable(this@MainActivity,if(expanded) "up" else "down",palette.secondary,17),null)
                }
            }
            lastSummary?.apply {
                // The action below already describes an unresolved last result.
                (parent as View).visibility=if((running && !expanded) || checked==null || last?.state in setOf("FAILED","SEND_FAILED","UNCERTAIN","WAITING_RETRY"))
                    View.GONE else View.VISIBLE
                text=last?.let { if(it.message.isNotBlank()) it.message else if(it.state=="EMPTY") tr(R.string.prefs_no_reminder) else stateName(it.state) } ?: tr(R.string.prefs_no_new)
                setTextColor(if(last==null) palette.secondary else if(last.message.isBlank()) batchStateColor(last.state) else ink)
                setOnClickListener { openSummaries() }
            }
            focusAlerts?.let { alerts ->
                val setup=if(settings.showSetup && t.state=="IDLE") setupStep() else 0
                val signature="$setup:${InboxListener.connected}:${TimerEngine.exact(this)}:${settings.enabled}:${report.issue?.id}:${report.status}:${report.count}:${report.gapAt}"
                if(alerts.tag==signature) return@let
                alerts.tag=signature
                alerts.removeAllViews()
                issueSlot?.removeAllViews()
                if(setup!=0) setupBanner(alerts,setup)
                if(setup==0 && !InboxListener.connected) quietAction(tr(R.string.design_listener_action),alerts,tint=palette.error) { openSystem(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                if(setup==0 && !TimerEngine.exact(this) && Build.VERSION.SDK_INT>=31) quietAction(tr(R.string.design_alarm_action),alerts,tint=palette.error) { openSystem(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }
                if(setup==0 && !settings.enabled) quietAction(tr(R.string.design_ai_disabled),alerts,tint=palette.secondary) { show(2) }
                val problem=report.issue
                val at=problem?.created ?: report.gapAt
                if(at!=null) {
                    val reason=if(report.count>1) tr(R.string.focus_attention,report.count) else tr(when(report.status) {
                        "WAITING_RETRY" -> R.string.focus_wait
                        "FAILED" -> R.string.focus_failed
                        "SEND_FAILED" -> R.string.focus_unsent
                        "UNCERTAIN" -> R.string.focus_uncertain
                        else -> R.string.focus_gap
                    })
                    val stamp=if(dayBucket(at)==R.string.prefs_today) displayTime(at) else briefTime(at)
                    val tone=if(report.status=="WAITING_RETRY") palette.waiting else palette.error
                    quietAction(tr(R.string.focus_attention_link,stamp,reason),issueSlot!!,tint=tone) { openSummaries() }.apply {
                        id=R.id.focus_issue; textSize=14f; setPadding(dp(14),0,dp(12),0)
                        layoutParams=LinearLayout.LayoutParams(-1,-2)
                        val surface=GradientDrawable().apply {
                            setColor((tone and 0x00ffffff) or 0x14000000); cornerRadius=dp(15).toFloat()
                        }
                        background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(palette.ripple),surface,null)
                    }
                }
            }
        }
    }
    private fun stateName(s: String)=mapOf("QUEUED" to tr(R.string.state_queued),"WAITING_RETRY" to tr(R.string.state_waiting_retry),"RETRY_ANALYZING" to tr(R.string.state_analyzing),"ANALYZING" to tr(R.string.state_analyzing),"READY" to tr(R.string.state_ready),"SENDING" to tr(R.string.state_sending),"DONE" to tr(R.string.state_done),"EMPTY" to tr(R.string.state_empty),"SEND_FAILED" to tr(R.string.state_send_failed),"FAILED" to tr(R.string.state_failed),"UNCERTAIN" to tr(R.string.state_uncertain))[s] ?: s
    private fun kindName(kind: String)=mapOf("private" to tr(R.string.kind_private),"group" to tr(R.string.kind_group),"message" to tr(R.string.kind_message),"mail" to tr(R.string.kind_mail),"sms" to tr(R.string.kind_sms),"call" to tr(R.string.kind_call),"missed_call" to tr(R.string.kind_missed_call))[kind] ?: tr(R.string.kind_unknown)
    private fun time(t: Long)=SimpleDateFormat(tr(R.string.date_pattern),Locale.forLanguageTag(settings.language.tag)).format(Date(t))
    private fun briefTime(at: Long): String = SimpleDateFormat("MM-dd HH:mm",Locale.forLanguageTag(settings.language.tag)).format(Date(at))
    private fun displayTime(at: Long): String = if(dayBucket(at)==R.string.prefs_older) briefTime(at)
        else SimpleDateFormat("HH:mm",Locale.forLanguageTag(settings.language.tag)).format(Date(at))
    private fun dayBucket(at: Long): Int {
        val day=java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val now=java.time.LocalDate.now()
        return when(day) {
            now -> R.string.prefs_today
            now.minusDays(1) -> R.string.prefs_yesterday
            else -> R.string.prefs_older
        }
    }
    internal fun openSummaries() {
        historyTab=0
        scrollPositions.remove(1)
        show(1)
    }
    private fun history() {
        quietAction(tr(R.string.design_filters),headerActions,"",palette.secondary) { show(3) }.apply {
            setCompoundDrawables(null,null,null,null); layoutParams=LinearLayout.LayoutParams(-2,-2)
            textSize=14f; minWidth=0
        }
        val tabs=row()
        val marker=View(this).apply {
            background=GradientDrawable().apply { setColor(accent); cornerRadius=dp(2).toFloat() }
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        content.addView(marker,LinearLayout.LayoutParams(dp(22),dp(3)).apply { topMargin=-dp(3) })
        val section=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        content.addView(section,LinearLayout.LayoutParams(-1,-2))
        var previousX: Float?=null
        tabs.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
            val x=tabs.getChildAt(historyTab).let { (it.left+it.right-dp(22))/2f }
            if(previousX!=x) {
                marker.animate().cancel()
                if(previousX!=null && ValueAnimator.areAnimatorsEnabled())
                    marker.animate().translationX(x).setDuration(210).setInterpolator(UiMotion.glide).start()
                else marker.translationX=x
                previousX=x
            }
        }
        fun showSection(animate: Boolean) {
            for(i in 0 until tabs.childCount) {
                val tab=tabs.getChildAt(i) as Button
                tab.isSelected=historyTab==i
                tab.setTextColor(if(tab.isSelected) ink else palette.secondary)
                UiStyle.text(tab,if(tab.isSelected) 600 else 400)
            }
            section.removeAllViews()
            historyRows(section)
            tabs.requestLayout()
            section.animate().cancel()
            if(animate && ValueAnimator.areAnimatorsEnabled()) {
                section.alpha=0.45f
                section.translationX=if(historyTab==0) -dp(12).toFloat() else dp(12).toFloat()
                section.animate().alpha(1f).translationX(0f).setDuration(190).setInterpolator(UiMotion.ease).start()
            } else {
                section.alpha=1f; section.translationX=0f
            }
        }
        headerActions.addView(ImageButton(this).apply {
            contentDescription=tr(R.string.refresh)
            setImageDrawable(UiSymbols.drawable(this@MainActivity,"refresh",accent,21))
            ripple(this)
            UiMotion.press(this)
            setOnClickListener {
                // Reload only the selected list. Keeping the header attached preserves press feedback.
                inboxRevision=Store.revision
                showSection(false)
                pageScroll?.scrollTo(0,0)
                if(ValueAnimator.areAnimatorsEnabled()) {
                    animate().cancel()
                    rotation=0f
                    animate().rotation(360f).setDuration(420).setInterpolator(UiMotion.glide).start()
                }
                Toast.makeText(context,tr(R.string.history_refreshed),Toast.LENGTH_SHORT).show()
            }
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        listOf(R.string.design_summaries,R.string.design_notifications).forEachIndexed { index,title ->
            button(tr(title),tabs) { if(historyTab!=index) { historyTab=index; showSection(true) } }.apply {
                background=null; textSize=17f; minWidth=dp(48); minimumHeight=dp(48)
                setPadding(dp(3),dp(6),dp(3),dp(8))
                layoutParams=LinearLayout.LayoutParams(-2,-2).apply { marginEnd=dp(20) }
            }
        }
        showSection(false)
    }
    private fun historyRows(section: LinearLayout) {
        Store(this).use { db ->
            if(historyTab==0) {
                val report=db.focusReport()
                val pending=db.pendingReview()
                val pinned=pending.mapTo(hashSetOf()) { it.id }
                val batches=db.batches().filterNot { it.id in pinned }
                if(pending.isNotEmpty() || report.gapAt!=null) groupCaption(tr(R.string.focus_review),section)
                report.gapAt?.let { at ->
                    val c=card(section)
                    label(tr(R.string.focus_gap_at,briefTime(at)),15f,parent=c).setTextColor(palette.error)
                    quietAction(tr(R.string.focus_reviewed),c,"check") {
                        Store(this).use { it.acknowledgeGap(at) }; FocusWidgets.refresh(this); show(1)
                    }.id=R.id.review_gap
                }
                pending.forEach { historyCard(section,db,it,true) }
                val emptyCheck=report.latest?.takeIf { it.batch==null }
                if(emptyCheck!=null) label(tr(R.string.focus_attention_link,briefTime(emptyCheck.at),tr(R.string.prefs_no_new)),14f,parent=section)
                if(batches.isEmpty() && pending.isEmpty() && report.gapAt==null && emptyCheck==null)
                    label(tr(R.string.history_empty),13f,parent=section)
                batches.groupBy { dayBucket(it.created) }.forEach { (day,items) ->
                    groupCaption(tr(day),section)
                    items.quietRuns().forEach { run ->
                        if(run.size==1) historyCard(section,db,run.single(),false)
                        else {
                            val caption=tr(R.string.summary_quiet_run,displayTime(run.last().created),displayTime(run.first().created),run.size)
                            expandable(section,caption,R.id.summary_quiet_group) { list ->
                                Store(this).use { store -> run.forEach { b -> historyCard(list,store,b,false) } }
                            }
                        }
                    }
                }
            } else {
                val notices=db.recent()
                if(notices.isEmpty()) label(tr(R.string.design_no_notifications),14f,parent=section)
                else notices.groupBy { dayBucket(it.at) }.forEach { (day,items) ->
                    groupCaption(tr(day),section)
                    val list=card(section).apply { setPadding(dp(16),dp(2),dp(12),dp(4)) }
                    items.forEachIndexed { i,n ->
                        if(i>0) divider(list,0)
                        noticeRow(list,n,false,grouped=true)
                    }
                }
            }
        }
    }
    private fun historyCard(section: LinearLayout,db: Store,b: Batch,pinned: Boolean) {
        val c=card(section)
        val unprocessed=b.state in setOf("QUEUED","WAITING_RETRY","FAILED")
        val ids=b.selectedIds()
        val related=if(ids.isEmpty()) emptyList() else db.notices(b.id).filter { it.id in ids }
        val total=db.noticeCount(b.id,unprocessed)
        val first=related.firstOrNull()
        val source=if(first!=null && !b.direct) {
            LinearLayout(this).apply {
                id=R.id.summary_source; orientation=LinearLayout.VERTICAL
                ripple(this); setOnClickListener { openBatch(b.id) }
                setOnLongClickListener { filterNotice(first); true }
                c.addView(this,LinearLayout.LayoutParams(-1,-2))
            }
        } else c
        if(b.urgentNow) {
            val heading=listOfNotNull(tr(R.string.urgent_title),first?.app,first?.title).filter { it.isNotBlank() }
            label(heading.joinToString(" · "),14f,true,c).setTextColor(accent)
        }
        if(b.watchNow) label(tr(R.string.watch_sent),13f,true,c).setTextColor(accent)
        val text=if(b.urgentNow && first!=null) first.body else b.message
        if(text.isNotBlank()) label(text,17f,parent=source).apply {
            if(source===c) setTextIsSelectable(true)
            setLineSpacing(dp(3).toFloat(),1f)
        }
        label("",13f,parent=source).text=coloredStatus("${displayTime(b.created)} · ${targetName(b.target)} · ",stateName(b.state),batchStateColor(b.state))
        if(b.instantKey.isNotEmpty()) label(tr(R.string.codes_record),12f,parent=c)
        if(b.error.isNotBlank()) label(LocaleHelper.renderError(this,b.error),14f,parent=c).setTextColor(palette.error)
        divider(c,2)
        val detail=when {
            first==null -> tr(R.string.design_details,total)
            total>related.size -> tr(R.string.summary_open_all,related.size,total-related.size)
            else -> tr(R.string.summary_related,related.size)
        }
        val rate=total>0 && !b.direct && b.instantKey.isEmpty() && b.state in setOf("DONE","EMPTY")
        val actions=if(rate) row(c) else c
        quietAction(detail,actions,tint=if(first==null) palette.secondary else accent) { openBatch(b.id) }.apply {
            id=R.id.summary_details; textSize=13f; setPadding(0,0,0,0); UiStyle.text(this)
            if(rate) layoutParams=LinearLayout.LayoutParams(0,-2,1f)
        }
        if(rate) quietAction(tr(R.string.feedback),actions,"",palette.secondary) { chooseFeedback(b) }.apply {
            id=R.id.summary_feedback; textSize=13f
            layoutParams=LinearLayout.LayoutParams(-2,-2).apply { marginStart=dp(8) }
            minWidth=dp(48); minimumWidth=dp(48); setPadding(0,0,0,0)
            setCompoundDrawables(null,null,null,null); gravity=Gravity.END or Gravity.CENTER_VERTICAL
        }
        if(!b.direct && b.instantKey.isEmpty() && b.message.isNotBlank() &&
            !VerificationCodes.containsCode("",b.message) && related.none { VerificationCodes.containsCode(it.title,it.body) }) {
            quietAction(tr(R.string.idea_convert),c,"calendar") { suggestPlan(b) }.id=R.id.idea_convert
        }
        if(b.state in setOf("FAILED","SEND_FAILED","UNCERTAIN") && (b.instantKey.isEmpty() || (settings.codesActive && VerificationCodes.fresh(b.created,System.currentTimeMillis())))) button(tr(R.string.retry_manual),c) {
            val other=settings.destination.takeIf { !b.direct && b.instantKey.isEmpty() && it!=b.target }
            val reason=when {
                b.state=="UNCERTAIN" -> tr(R.string.retry_uncertain_target,targetName(b.target))
                b.watchNow -> tr(R.string.watch_retry)
                b.urgentNow -> tr(R.string.urgent_retry)
                b.state=="SEND_FAILED" -> tr(R.string.retry_send)
                else -> tr(R.string.retry_analysis)
            }
            fun retry(target: DeliveryTarget) {
                BatchEngine.retry(this,b.id,target)
                show(1)
            }
            val dialog=alert().setTitle(tr(R.string.retry_title)).setMessage(reason+"\n\n"+tr(R.string.retry_same_target,targetName(b.target)))
                .setNegativeButton(tr(R.string.cancel),null)
                .setPositiveButton(tr(R.string.retry_confirm)) { _,_ -> retry(b.target) }
            if(other!=null) dialog.setNeutralButton(tr(R.string.retry_alternate,targetName(other))) { _,_ -> retry(other) }
            dialog.show()
        }
        if(pinned && b.state!="WAITING_RETRY") quietAction(tr(R.string.focus_reviewed),c,"check",palette.secondary) {
            Store(this).use { it.markReviewed(b.id) }; FocusWidgets.refresh(this); show(1)
        }.id=R.id.review_batch
    }
    private fun noticeRow(c: LinearLayout,n: Notice,excluded: Boolean,grouped: Boolean=false) {
        val header=row(c).apply { setOnLongClickListener { filterNotice(n); true } }
        label(listOf(n.app,n.title).filter(String::isNotBlank).joinToString(" · "),14f,true,header).apply {
            layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) }
        }
        label(if(grouped) displayTime(n.at) else time(n.at),12f,parent=header).layoutParams=LinearLayout.LayoutParams(-2,-2)
        quietAction("",header,"more") { filterNotice(n) }.apply {
            layoutParams=LinearLayout.LayoutParams(dp(48),dp(48)); setPadding(dp(14),dp(12),dp(14),dp(12))
            id=R.id.notice_actions; contentDescription=tr(R.string.rule_menu); tooltipText=contentDescription
        }
        label(n.body.ifBlank { tr(R.string.body_hidden) },16f,parent=c).apply {
            setPadding(0,0,dp(4),dp(16)); setTextIsSelectable(true); setLineSpacing(dp(2).toFloat(),1f)
            setOnLongClickListener { filterNotice(n); true }
        }
        if(excluded) label(tr(R.string.audit_filtered),12f,parent=c)
    }
    private fun showNotices(notices: List<Notice>,audit: Boolean=false,batch: Batch?=null) {
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(16)) }
        if(batch!=null) {
            if(batch.message.isNotBlank() && !batch.direct) label(batch.message,17f,parent=list).apply {
                setTextIsSelectable(true); setLineSpacing(dp(3).toFloat(),1f)
            }
            val stamp=if(batch.roundId>0 && !batch.direct) {
                val end=if(batch.roundEnd>0) displayTime(batch.roundEnd) else tr(R.string.focus_window_open)
                displayTime(batch.roundStart)+" – "+end
            } else displayTime(batch.created)
            label("",13f,parent=list).text=coloredStatus("$stamp · "+targetName(batch.target)+" · ",stateName(batch.state),batchStateColor(batch.state))
            if(batch.error.isNotBlank()) label(LocaleHelper.renderError(this,batch.error),13f,parent=list).setTextColor(palette.error)
        }
        val ids=batch?.selectedIds().orEmpty()
        val (related,remaining)=notices.partition { it.id in ids }
        val filters=if(audit) Store(this).use { it.filters() } else emptyList()
        fun rows(target: LinearLayout,records: List<Notice>) {
            records.forEach { n ->
                divider(target,0)
                noticeRow(target,n,filters.any { it.matches(n) })
            }
        }
        if(related.isEmpty()) {
            label(if(audit) tr(R.string.audit_help) else tr(R.string.unprocessed_help),12f,parent=list)
            rows(list,notices)
        } else {
            groupCaption(tr(R.string.summary_related,related.size),list)
            rows(list,related)
            if(remaining.isNotEmpty()) expandable(list,resources.getQuantityString(R.plurals.summary_more,remaining.size,remaining.size),R.id.summary_more) {
                rows(it,remaining)
            }
        }
        noticeDialog=alert().setTitle(tr(if(related.isEmpty()) R.string.batch_complete_records else R.string.summary_heading)).setView(ScrollView(this).apply { addView(list) }).setPositiveButton(tr(R.string.close),null).show()
    }
    internal fun filterNotice(n: Notice,returnPage: Int=1) {
        val actions=Feedback.entries.filter { it!=Feedback.MENTIONS || (n.kind=="group" && n.title.isNotBlank()) }
        val options=actions.map { tr(it.titleId) }+listOf(tr(R.string.filter_notice),tr(R.string.watch_source_menu))+
            (if(n.body.isNotBlank()) listOf(tr(R.string.rule_copy)) else emptyList())+
            (if(n.body.isNotBlank() && !VerificationCodes.containsCode(n.title,n.body)) listOf(tr(R.string.idea_convert)) else emptyList())
        alert().setTitle(n.title.ifBlank { n.app }).setItems(options.toTypedArray()) { _,which ->
            if(which==actions.size+3) {
                noticeDialog?.dismiss()
                reviewIdea(PlanSuggestion.manual("notice/"+n.id+"/"+n.at,n.body))
                return@setItems
            }
            if(which==actions.size+2) {
                val clip=android.content.ClipData.newPlainText(tr(R.string.rule_copy),n.body)
                clip.description.extras=android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE",true) }
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
                if(Build.VERSION.SDK_INT<33) toast(tr(R.string.rule_copied))
                return@setItems
            }
            noticeDialog?.dismiss()
            when(which) {
                actions.size -> excludeNotice(n,returnPage)
                actions.size+1 -> {
                    draft.watch=WatchEditor(NoticeMatch(n.pkg,n.app,n.title,""))
                    show(WATCH_PAGE)
                    draft.returnTo=returnPage
                }
                else -> feedbackEditor(n,actions[which],returnPage)
            }
        }.show()
    }
    internal fun excludeNotice(n: Notice,returnPage: Int) {
        val choices=mutableListOf(tr(R.string.filter_body_option,n.app),tr(R.string.filter_app_option,n.app))
        if(n.channelId.isNotBlank()) choices.add(tr(R.string.filter_channel_option,n.app,n.channelId))
        alert().setTitle(tr(R.string.filter_scope_title)).setItems(choices.toTypedArray()) { _,which ->
            val kind=when(which) { 0 -> "body"; 1 -> "app"; else -> "channel" }
            val value=when(kind) { "body" -> n.body; "channel" -> n.channelId; else -> "" }
            val scope=when(kind) {
                "body" -> tr(R.string.filter_body_scope,n.app,n.body.ifBlank { tr(R.string.filter_empty_scope) })
                "channel" -> tr(R.string.filter_channel_scope,n.app,n.channelId)
                else -> tr(R.string.filter_app_scope,n.app)
            }
            confirmExclusion(Store.Filter(0,kind,n.pkg,n.app,value),scope,returnPage)
        }.show()
    }
    internal fun field(title: String,value: String,secret: Boolean=false,multiline: Boolean=false,parent: LinearLayout=content): EditText {
        label(title,14f,true,parent)
        return EditText(this).also { it.contentDescription=title; it.isSaveEnabled=false; it.setText(value); it.textSize=14f; it.inputType=if(secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else if(multiline) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE else InputType.TYPE_CLASS_TEXT; it.setSingleLine(!multiline); if(secret) it.maskSecret(); UiStyle.field(it); parent.addView(it,LinearLayout.LayoutParams(-1,-2)) }
    }
    private fun backgroundPage() {
        subpage(tr(R.string.prefs_background))
        label(tr(R.string.background_intro),13f)
        val state=BackgroundGuide.read(this)
        val autostart=card(); label(tr(R.string.autostart_title),17f,true,autostart)
        label(tr(BackgroundGuide.autoLaunchGuide(),tr(R.string.app_name)),14f,parent=autostart)
        label(tr(R.string.autostart_manual),12f,parent=autostart)
        button(tr(R.string.app_details),autostart) { openAppDetails() }
        button(tr(R.string.system_settings),autostart) { openSystem(Intent(AndroidSettings.ACTION_SETTINGS)) }

        val battery=card(); label(tr(R.string.battery_step_title),17f,true,battery)
        label(tr(if(state.batteryExempt) R.string.battery_optimization_off else R.string.battery_optimization_on),15f,true,battery).setTextColor(availabilityColor(state.batteryExempt))
        label(tr(R.string.battery_step_help),14f,parent=battery)
        if(BackgroundGuide.isHonorOrHuawei()) label(tr(R.string.battery_honor_help),13f,parent=battery)
        button(tr(if(state.batteryExempt) R.string.battery_settings else R.string.battery_request),battery,primary=!state.batteryExempt) {
            val current=BackgroundGuide.read(this)
            if(!BackgroundGuide.openBatteryScreens(packageName,current.batteryExempt) { startActivity(it) }) toast(tr(R.string.battery_entry_missing))
        }
        if(state.powerSaveMode) {
            label(tr(R.string.power_saver_active),15f,true,battery).setTextColor(palette.error)
            label(tr(R.string.power_saver_help),13f,parent=battery)
            button(tr(R.string.power_saver_settings),battery) { openSystem(Intent(AndroidSettings.ACTION_BATTERY_SAVER_SETTINGS)) }
        }

        val taskLock=card(); label(tr(R.string.task_lock_title),17f,true,taskLock)
        label(tr(R.string.task_lock_help,tr(R.string.app_name)),14f,parent=taskLock)
        if(settings.hideRecents) label(tr(R.string.task_lock_hidden_help),13f,true,taskLock)

        val authorized=notificationAccess()
        val permissions=card(); label(tr(R.string.background_permissions_title),17f,true,permissions)
        statusLine(R.string.status_access,tr(if(authorized) R.string.access_granted else R.string.access_missing),authorized,permissions)
        statusLine(R.string.status_connection,tr(if(InboxListener.connected) R.string.connection_active else R.string.connection_missing),InboxListener.connected,permissions)
        val exact=TimerEngine.exact(this)
        statusLine(R.string.status_alarm,tr(if(exact) R.string.alarm_available else R.string.alarm_missing),exact,permissions)
        statusLine(R.string.status_background,
            tr(when(state.backgroundRestricted) { true -> R.string.background_restricted; false -> R.string.background_not_reported; null -> R.string.background_unsupported }),
            state.backgroundRestricted?.not(),permissions)
        button(tr(R.string.notification_access_settings),permissions) { openSystem(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        if(Build.VERSION.SDK_INT>=31) button(tr(R.string.alarm_settings),permissions) { openSystem(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }
        button(tr(R.string.refresh_status),permissions) { show(4) }
        recentTaskPreference()
    }
    private fun recentTaskPreference() {
        val am=getSystemService(ActivityManager::class.java)
        val recents=card(); label(tr(R.string.recents_title),17f,true,recents)
        label(tr(R.string.recents_help),13f,parent=recents)
        val hidden=Switch(this).apply { UiStyle.toggle(this); text=tr(R.string.recents_hide); isChecked=settings.hideRecents }; recents.addView(hidden)
        hidden.setOnCheckedChangeListener { _,on ->
            fun apply(value: Boolean) { settings.hideRecents=value; am.appTasks.forEach { it.setExcludeFromRecents(value) } }
            if(on) alert().setTitle(tr(R.string.recents_confirm_title)).setMessage(tr(R.string.recents_confirm_text))
                .setNegativeButton(tr(R.string.cancel)) { _,_ -> hidden.isChecked=false }.setPositiveButton(tr(R.string.hide)) { _,_ -> apply(true) }.setOnCancelListener { hidden.isChecked=false }.show()
            else apply(false)
        }
    }
    internal fun targetName(target: DeliveryTarget) = tr(if(target==DeliveryTarget.LOCAL) R.string.delivery_local else R.string.delivery_feishu)
    internal fun refreshLocalStatus() {
        val state=LocalNotifier.status(this)
        localStatusView?.apply {
            if(page==0) visibility=if(state==LocalNoticeStatus.READY) View.GONE else View.VISIBLE
            text=tr(when(state) {
                LocalNoticeStatus.READY -> R.string.local_status_ready
                LocalNoticeStatus.PERMISSION_MISSING -> if(page==5 || page==DELIVERY_PAGE) R.string.local_status_permission else R.string.design_local_permission
                LocalNoticeStatus.APP_BLOCKED -> if(page==5 || page==DELIVERY_PAGE) R.string.local_status_app else R.string.design_local_app
                LocalNoticeStatus.CHANNEL_BLOCKED -> if(page==5 || page==DELIVERY_PAGE) R.string.local_status_channel else R.string.design_local_channel
            })
            setTextColor(availabilityColor(state==LocalNoticeStatus.READY))
            UiStyle.text(this,if(state==LocalNoticeStatus.READY) 400 else 500)
            if(page!=5 && page!=DELIVERY_PAGE && state!=LocalNoticeStatus.READY) {
                minimumHeight=dp(48); gravity=Gravity.CENTER_VERTICAL
                setCompoundDrawables(null,null,UiSymbols.drawable(this@MainActivity,"arrow",palette.error,20),null)
                setOnClickListener { show(5) }
                contentDescription=text.toString()+" · "+tr(R.string.design_open_permission)
            } else { setCompoundDrawables(null,null,null,null); setOnClickListener(null); isClickable=false; minimumHeight=0; contentDescription=null }
        }
    }
    private fun localNotificationPage() {
        subpage(tr(R.string.prefs_dnd))
        localControls(content,standalone=true)
    }
    override fun onRequestPermissionsResult(requestCode: Int,permissions: Array<out String>,grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==CALENDAR_PERMISSION) calendarGranted()
        if(requestCode==701) { if(page==5 || page==DELIVERY_PAGE) show(page) else refreshLocalStatus() }
    }
    @Deprecated("Android document picker")
    override fun onActivityResult(requestCode: Int,resultCode: Int,data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        if(resultCode==RESULT_OK && data?.data!=null && requestCode in PAIR_PLAN..EXPORT_CALENDAR)
            syncFile(requestCode,data.data!!)
        if(resultCode==RESULT_OK && data?.data!=null && requestCode in PLAN_IMPORT..PLAN_CSV)
            plannerFile(requestCode,data.data!!)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleNotificationIntent(intent) }
    private fun handleNotificationIntent(incoming: Intent?) {
        if(incoming?.action==Intent.ACTION_VIEW && incoming.data?.scheme=="stillbrief") {
            setIntent(Intent(this,MainActivity::class.java))
            show(SYNC_PAGE)
            importPairLink(incoming.dataString.orEmpty())
            return
        }
        if(incoming?.action==FocusWidgets.OPEN_ACTION) {
            if(incoming.getIntExtra("widget_page",0)==TODAY_PAGE) {
                planner.date=null
                planner.week=false
                planner.budget=false
                planner.original=false
                planner.viewDate=null
            }
            val page=incoming.getIntExtra("widget_page",0).coerceIn(TODAY_PAGE,2)
            setIntent(Intent(this,MainActivity::class.java))
            noticeDialog?.dismiss()
            if(page==1) openSummaries() else show(page,resetScroll=page==TODAY_PAGE)
            return
        }
        val id=LocalNotifier.batchFromIntent(incoming) ?: return
        setIntent(Intent(this,MainActivity::class.java))
        noticeDialog?.dismiss(); openSummaries()
        openBatch(id)
    }
    private fun openBatch(id: Long) {
        Store(this).use { db ->
            val batch=db.get(id)
            if(batch==null) toast(tr(R.string.batch_missing)) else {
                val waiting=batch.state in setOf("QUEUED","WAITING_RETRY","FAILED")
                showNotices(if(waiting) db.visibleNotices(id) else db.notices(id),!waiting,batch)
            }
        }
    }
    private fun rememberScroll() { pageScroll?.let { scrollPositions[page]=it.scrollY } }
    private fun clearPickers() { settingsPickers.forEach { it.onItemSelectedListener=null }; settingsPickers.clear() }
    private fun dismissPageDialogs() {
        durationSheet?.dismiss(); durationSheet=null
        dialogs.toList().forEach { it.dismiss() }; dialogs.clear(); noticeDialog=null
    }
    internal fun alert(): AlertDialog.Builder = object: MintDialogBuilder(this) {
        override fun create(): AlertDialog = super.create().also { dialog ->
            dialogs.add(dialog); dialog.setOnDismissListener { dialogs.remove(dialog) }
        }
    }
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshLanguage(LocaleHelper.current(this),newConfig)
    }
    private fun updateResources(language: UiLanguage,configuration: Configuration) {
        val effective=Appearance.configuration(configuration,settings.appearance)
        uiResources=LocaleHelper.resourcesFor(baseContext,language,effective)
        // Replace the old theme, including its native input/switch colors, on the same Window.
        theme.setTo(resources.newTheme().apply { applyStyle(R.style.AppTheme,true) })
        appliedNight=(effective.uiMode and Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES
    }
    @Suppress("DEPRECATION")
    private fun applyWindowColors() {
        // Accessing decorView installs it before PhoneWindow resolves its insets controller.
        val decor=window.decorView
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(palette.background))
        // Replacing the window background can clear the system-bar padding on a singleTop resume.
        decor.requestApplyInsets()
        window.statusBarColor=palette.background; window.navigationBarColor=palette.background
        if(Build.VERSION.SDK_INT>=30) {
            val appearance=android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if(appliedNight) 0 else appearance,appearance)
        } else {
            val flags=View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            decor.systemUiVisibility=(decor.systemUiVisibility and flags.inv()) or if(appliedNight) 0 else flags
        }
    }
    internal fun refreshLanguage(language: UiLanguage,configuration: Configuration=baseContext.resources.configuration,force: Boolean=false) {
        val oldNight=appliedNight
        updateResources(language,configuration)
        applyWindowColors()
        if(appliedLanguage==language && oldNight==appliedNight && !force) return
        appliedLanguage=language
        rememberScroll()
        captureForm?.invoke()
        captureForm=null; clearPickers(); dismissPageDialogs(); uiGeneration++
        pageTransition.clear(); pageScroll=null
        createChrome(); show(page)
    }
    internal fun openSystem(intent: Intent) {
        try { startActivity(intent) }
        catch(_: ActivityNotFoundException) { openAppDetails() }
        catch(_: SecurityException) { openAppDetails() }
    }
    private fun openAppDetails() {
        try { startActivity(Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:$packageName"))) }
        catch(_: ActivityNotFoundException) { toast(tr(R.string.app_details_missing)) }
        catch(_: SecurityException) { toast(tr(R.string.system_shortcut_blocked)) }
    }
    @Suppress("DEPRECATION")
    override fun onBackPressed() { if(page>=3) closePage() else super.onBackPressed() }
    internal fun toast(message: String)=Toast.makeText(this,message,Toast.LENGTH_LONG).show()
}
