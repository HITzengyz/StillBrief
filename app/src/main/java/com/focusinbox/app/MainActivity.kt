package com.focusinbox.app

import android.animation.ObjectAnimator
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
import android.app.NotificationManager
import android.content.ComponentName
import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import android.content.Intent
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RotateDrawable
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
    private lateinit var content: LinearLayout
    private lateinit var settings: Settings
    private val handler=Handler(Looper.getMainLooper())
    private var page=0
    private var resumed=false
    private var uiResources: Resources?=null
    private var appliedLanguage: UiLanguage?=null
    private var appliedNight=false
    private var uiGeneration=0
    private var pageScroll: ScrollView?=null
    private val scrollPositions=mutableMapOf<Int,Int>()
    private val settingsPickers=mutableListOf<Spinner>()
    private val dialogs=mutableSetOf<Dialog>()
    override fun getResources(): Resources = uiResources ?: super.getResources()
    override fun getAssets(): AssetManager = uiResources?.assets ?: super.getAssets()
    private lateinit var pageHost: GlassPageHost
    private lateinit var pageActions: LinearLayout
    private lateinit var pageTransition: PageTransition
    private lateinit var navigation: FocusNavigation
    private lateinit var headerActions: LinearLayout
    private var focusProgress: FocusProgressView?=null
    private var focusAlerts: LinearLayout?=null
    private var historyTab=0
    private var clock: CountdownTextView?=null
    private var status: TextView?=null
    private var roundNote: TextView?=null
    private var pending: TextView?=null
    private var nextCheck: TextView?=null
    private var lastSummary: TextView?=null
    private var startButton: Button?=null
    private var pauseButton: Button?=null
    private var dimButton: Button?=null
    private var dimFocus: DimFocusDialog?=null
    private var restButton: Button?=null
    private var analyzeButton: Button?=null
    private var modeButton: Button?=null
    private var noticeDialog: AlertDialog?=null
    private var durationSheet: DurationPicker?=null
    private var localStatusView: TextView?=null
    private var apiKeyField: ApiKeyField?=null
    private var savedForm: SettingsDraft?=null
    private var captureForm: (() -> SettingsDraft)?=null
    private fun tr(id: Int,vararg args: Any): String = getString(id,*args)
    override fun attachBaseContext(base: Context) { super.attachBaseContext(LocaleHelper.wrap(base)) }
    override fun onRetainNonConfigurationInstance(): Any {
        rememberScroll()
        return RetainedScreen(page,if(page==2) captureForm?.invoke() ?: savedForm else savedForm,
            scrollPositions.toMap(),dimFocus?.session)
    }
    private val tick=object: Runnable { override fun run() { if(page==0) update(); handler.postDelayed(this,1000) } }
    private val palette get()=Palette(this)
    private val ink get()=palette.text
    private val accent get()=palette.accent
    private fun dp(n: Int)=(n*resources.displayMetrics.density).toInt()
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
        savedForm=retained?.draft
        scrollPositions.putAll(retained?.scrollPositions ?: emptyMap())
        createChrome()
        show(retained?.page ?: 0)
        retained?.dimSession?.let { showDimFocus(it) }
        handleNotificationIntent(intent)
    }
    override fun onResume() {
        super.onResume()
        resumed=true
        applyWindowColors()
        getSystemService(ActivityManager::class.java).appTasks.forEach { it.setExcludeFromRecents(settings.hideRecents) }
        if(page==4 || page==5) show(page)
        if(localStatusView!=null && page!=5) refreshLocalStatus()
        if(page==0) update(animateClock=false)
        handler.removeCallbacks(tick); handler.post(tick)
    }
    override fun onPause() {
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
    override fun onDestroy() { handler.removeCallbacks(tick); pageTransition.clear(); clearPickers(); dimFocus?.dismiss(); dismissPageDialogs(); captureForm=null; super.onDestroy() }
    private fun label(text: String,size: Float=15f,bold: Boolean=false,parent: LinearLayout=content): TextView = TextView(this).also {
        it.text=text; it.textSize=size; it.setTextColor(if(size<=13f) palette.secondary else ink); it.setPadding(0,dp(6),0,dp(6)); UiStyle.text(it,if(bold) 600 else 400); parent.addView(it)
    }
    private fun button(text: String,parent: LinearLayout=content,primary: Boolean=false,action: ()->Unit): Button = Button(this).also {
        it.text=text; it.isAllCaps=false; it.textSize=15f; UiStyle.text(it,500); it.setTextColor(if(primary) palette.onAccent else accent)
        UiMotion.press(it); it.elevation=0f; it.minimumHeight=dp(54); it.setPadding(dp(12),dp(10),dp(12),dp(10))
        it.background=if(primary) UiStyle.primary(this) else {
            val shape=GradientDrawable().apply { setColor(palette.control); cornerRadius=dp(14).toFloat() }
            android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(palette.ripple),shape,null)
        }
        parent.addView(it,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(5) }); it.setOnClickListener { action() }
    }
    private fun card(parent: LinearLayout=content): LinearLayout = LinearLayout(this).also {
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
        label(tr(R.string.app_name),22f,true,top).apply {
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
    private fun show(which: Int) {
        // A system theme change rebuilds the focus page underneath the dim window.
        if(which!=0) dimFocus?.dismiss()
        dimButton=null
        val previous=page
        if(::content.isInitialized) UiMotion.settle(content)
        rememberScroll(); clock?.settle(); apiKeyField?.conceal(); apiKeyField=null; clearPickers(); uiGeneration++
        if(page==2) savedForm=captureForm?.invoke() ?: savedForm
        captureForm=null; localStatusView=null
        pageActions.removeAllViews(); pageActions.visibility=View.GONE
        page=which; nextCheck=null; lastSummary=null; focusProgress=null; focusAlerts=null; clock=null; status=null; roundNote=null; pending=null; startButton=null; pauseButton=null; restButton=null; analyzeButton=null; modeButton=null
        val scroll=pageHost.newScroll(); pageScroll=scroll
        val generation=uiGeneration
        val restoreY=scrollPositions[which] ?: 0
        if(restoreY>0) scroll.addOnLayoutChangeListener(object: View.OnLayoutChangeListener {
            override fun onLayoutChange(view: View,l: Int,t: Int,r: Int,b: Int,oldL: Int,oldT: Int,oldR: Int,oldB: Int) {
                scroll.removeOnLayoutChangeListener(this)
                if(generation==uiGeneration && pageScroll===scroll) scroll.scrollTo(0,restoreY)
            }
        })
        content=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(4),dp(20),dp(24)) }
        scroll.addView(content)
        headerActions.removeAllViews()
        navigation.select(which.coerceAtMost(2),resumed)
        when(which) { 0 -> home(); 1 -> history(); 2 -> preferences(); 3 -> filtersPage(); 4 -> backgroundPage(); 5 -> localNotificationPage() }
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
    private fun row(parent: LinearLayout=content): LinearLayout = LinearLayout(this).also {
        it.gravity=Gravity.CENTER_VERTICAL; parent.addView(it,LinearLayout.LayoutParams(-1,-2))
    }
    private fun quietAction(text: String,parent: LinearLayout=content,icon: String="chevron",tint: Int=accent,action: ()->Unit): Button = button(text,parent,action=action).apply {
        minimumHeight=dp(48); gravity=Gravity.CENTER_VERTICAL or Gravity.START; setTextColor(tint)
        setCompoundDrawablesWithIntrinsicBounds(null,null,UiSymbols.drawable(this@MainActivity,icon,tint,18),null)
        background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(palette.ripple),android.graphics.drawable.ColorDrawable(Color.TRANSPARENT),null)
    }
    private fun availabilityColor(available: Boolean?)=when(available) { true -> palette.success; false -> palette.error; null -> palette.secondary }
    private fun batchStateColor(state: String)=when(state) {
        "DONE","EMPTY" -> palette.success
        "FAILED","SEND_FAILED" -> palette.error
        else -> palette.secondary
    }
    private fun coloredStatus(prefix: String,value: String,color: Int): CharSequence = android.text.SpannableStringBuilder(prefix).append(
        value,android.text.style.ForegroundColorSpan(color),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    private fun statusLine(title: Int,value: String,available: Boolean?,parent: LinearLayout) {
        label("",14f,parent=parent).text=coloredStatus(tr(R.string.status_prefix,tr(title)),value,availabilityColor(available))
    }
    private fun divider(parent: LinearLayout=content,space: Int=8) {
        parent.addView(View(this).apply { setBackgroundColor(palette.outline); alpha=0.65f; importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },
            LinearLayout.LayoutParams(-1,dp(1).coerceAtLeast(1)).apply { topMargin=dp(space); bottomMargin=dp(space) })
    }
    private fun subpage(title: String) {
        val heading=row()
        quietAction(tr(R.string.design_back),heading,"back") { show(2) }.apply { layoutParams=LinearLayout.LayoutParams(dp(84),dp(48)) }
        label(title,22f,true,heading).layoutParams=LinearLayout.LayoutParams(0,-2,1f)
    }
    private fun home() {
        modeButton=quietAction("",headerActions,"down") { chooseFocusMode() }.apply {
            id=R.id.focus_mode_menu; textSize=14f; layoutParams=LinearLayout.LayoutParams(-2,-2)
            compoundDrawablePadding=dp(6); gravity=Gravity.CENTER
            setPadding(dp(13),0,dp(7),0); minWidth=0
        }
        val dial=FrameLayout(this)
        // Leave room for the running controls above the floating bar on shorter screens.
        val dialHeight=(resources.configuration.screenHeightDp-392).coerceIn(272,302)
        content.addView(dial,LinearLayout.LayoutParams(-1,dp(dialHeight)).apply { topMargin=dp(if(dialHeight<302) 4 else 12) })
        focusProgress=FocusProgressView(this).also { dial.addView(it,FrameLayout.LayoutParams(-1,-1)) }
        val center=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; gravity=Gravity.CENTER; setPadding(dp(32),0,dp(32),0) }
        dial.addView(center,FrameLayout.LayoutParams(-1,-1))
        status=label("",14f,parent=center).apply {
            id=R.id.round_progress; gravity=Gravity.CENTER; setTextColor(palette.secondary)
            layoutParams=LinearLayout.LayoutParams(dp(dialHeight/2),dp(48)); maxLines=1
            setAutoSizeTextTypeUniformWithConfiguration(10,14,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        clock=CountdownTextView(this).apply {
            textSize=65f; setTextColor(ink); setPadding(0,0,0,0); UiStyle.text(this,550,numbers=true)
            id=R.id.focus_clock; fontFeatureSettings="'tnum'"; gravity=Gravity.CENTER; maxLines=1
            setAutoSizeTextTypeUniformWithConfiguration(24,66,2,android.util.TypedValue.COMPLEX_UNIT_SP)
            contentDescription=tr(R.string.timer_adjust_description); setOnClickListener { editDuration() }
        }
        center.addView(clock,LinearLayout.LayoutParams(dp(208),-2))
        label(tr(R.string.design_tap_duration),13f,parent=center).apply {
            layoutParams=LinearLayout.LayoutParams(-2,-2)
            gravity=Gravity.CENTER; setTextColor(accent); minimumHeight=dp(48)
            setCompoundDrawablesRelative(UiSymbols.drawable(this@MainActivity,"edit",accent,15),null,null,null)
            compoundDrawablePadding=dp(5); setOnClickListener { editDuration() }
        }
        roundNote=label("",14f).apply {
            id=R.id.round_note; gravity=Gravity.CENTER; setTextColor(palette.secondary)
            setPadding(0,0,0,dp(5)); maxLines=1
            layoutParams=LinearLayout.LayoutParams(-1,dp(32))
            setAutoSizeTextTypeUniformWithConfiguration(10,15,1,android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        val primary=row().apply { isBaselineAligned=false; gravity=Gravity.TOP; setPadding(0,dp(5),0,0) }
        fun changeTimer(action: ()->Unit) {
            action()
            // The primary buttons exchange places in the same slot. Only the rows below need to move.
            UiMotion.changeLayout(content,fixed=primary) { update(animateClock=false) }
            focusProgress?.respond()
        }
        startButton=button(tr(R.string.timer_start),primary,primary=true) { changeTimer { TimerEngine.start(this) } }
        pauseButton=button(tr(R.string.timer_pause),primary,primary=true) { changeTimer { TimerEngine.pause(this) } }
        for (action in listOf(startButton,pauseButton)) action?.apply {
            layoutParams=LinearLayout.LayoutParams(0,-1,1.22f)
            textSize=16f; minimumHeight=dp(56); UiStyle.text(this,600)
            background=UiStyle.primary(this@MainActivity,28)
        }
        dimButton=button(tr(R.string.dim_start),primary) {
            if(startButton?.visibility==View.VISIBLE) TimerEngine.start(this)
            val timer=Store(this).use { it.timer() }
            if(timer.state=="RUNNING" && dimFocus==null) showDimFocus(DimFocusDialog.Session(timer.roundId))
            update(animateClock=false)
        }.apply {
            id=R.id.dim_focus
            layoutParams=LinearLayout.LayoutParams(0,-1,1f).apply { marginStart=dp(10) }
            minimumHeight=dp(56); setPadding(dp(5),dp(10),dp(5),dp(10))
            if(resources.configuration.run { screenWidthDp-54 < 260*fontScale }) textSize=13f
            background=android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(palette.ripple),
                GradientDrawable().apply { setColor(palette.selected); cornerRadius=dp(28).toFloat() },null)
        }
        restButton=quietAction(tr(R.string.design_end),icon="") { changeTimer { TimerEngine.rest(this) }; toast(tr(R.string.batch_started)) }.apply {
            gravity=Gravity.CENTER; setTextColor(palette.secondary); contentDescription=tr(R.string.timer_rest)
            setCompoundDrawables(null,null,null,null)
        }
        val info=card()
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
        val summary=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(4),dp(9),dp(4),0) }
        content.addView(summary)
        quietAction(tr(R.string.design_last_round),summary) { historyTab=0; show(1) }.apply { layoutParams=LinearLayout.LayoutParams(-1,-2); setPadding(0,0,0,0); setTextColor(palette.secondary); textSize=13f }
        lastSummary=label("",16f,parent=summary).apply { setPadding(0,0,0,dp(8)); setLineSpacing(dp(3).toFloat(),1f) }
        focusAlerts=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }; content.addView(focusAlerts)
        if(settings.enabled && settings.destination==DeliveryTarget.LOCAL) {
            localStatusView=label("",14f)
            refreshLocalStatus()
        }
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
        FocusModePicker(this,selected,minutes) { mode -> TimerEngine.setMode(this,mode); update() }.also { dialog ->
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
            if(t.state=="RUNNING" && t.end<=System.currentTimeMillis()) { TimerEngine.finish(this,t.token); t=db.timer() }
            dimFocus?.takeIf { it.isShowing }?.let { if(resumed) it.render(t,db); return }
            val millis=when(t.state) { "RUNNING" -> (t.end-System.currentTimeMillis()).coerceAtLeast(0); "PAUSED" -> t.remaining; else -> settings.minutes*60_000L }
            val mode=if(t.state=="IDLE") settings.focusMode else t.mode
            modeButton?.apply {
                val name=tr(if(mode==FocusMode.LOOP) R.string.focus_mode_loop else R.string.focus_mode_single)
                text=name
                contentDescription=tr(R.string.focus_mode_menu_description,name)
            }
            val count=db.pendingCount()
            analyzeButton?.apply { isEnabled=t.state!="IDLE" && count>0; alpha=if(isEnabled) 1f else 0.45f }
            startButton?.apply { visibility=if(t.state=="RUNNING") View.GONE else View.VISIBLE; text=if(t.state=="PAUSED") tr(R.string.timer_resume) else tr(R.string.timer_start) }
            pauseButton?.visibility=if(t.state=="RUNNING") View.VISIBLE else View.GONE
            updateDimButton(t.state)
            restButton?.visibility=if(t.state=="IDLE") View.GONE else View.VISIBLE
            val sec=(millis+999)/1000; clock?.apply { setCountdown("%02d:%02d".format(sec/60,sec%60),animateClock && t.state=="RUNNING"); contentDescription=text.toString()+" · "+tr(R.string.timer_adjust_description) }
            val loop=mode==FocusMode.LOOP
            status?.text=when(t.state) {
                "RUNNING" -> if(loop) t.roundProgress(resources) else tr(R.string.design_focusing)
                "PAUSED" -> if(loop) tr(R.string.round_paused,t.completedRounds+1) else tr(R.string.design_paused)
                else -> if(loop && t.mode==FocusMode.LOOP && t.completedRounds>0) tr(R.string.round_last,t.completedRounds) else tr(R.string.design_ready)
            }
            roundNote?.apply {
                visibility=if(t.state=="IDLE") View.INVISIBLE else View.VISIBLE
                if(visibility==View.VISIBLE) RoundNotes.bind(this,t)
            }
            val last=db.batches().firstOrNull()
            focusProgress?.progress=if(t.state=="IDLE") 1f else (millis.toFloat()/t.interval.coerceAtLeast(1)).coerceIn(0f,1f)
            pending?.text=tr(R.string.design_notice_count,count)
            nextCheck?.text=if(t.state=="RUNNING") android.text.format.DateFormat.getTimeFormat(this).format(Date(t.end)) else "—"
            lastSummary?.apply {
                (parent as View).visibility=if(last==null) View.GONE else View.VISIBLE
                text=last?.let { if(it.message.isNotBlank()) it.message else stateName(it.state) }.orEmpty()
                setTextColor(if(last!=null && last.message.isBlank()) batchStateColor(last.state) else ink)
            }
            focusAlerts?.let { alerts ->
                val signature="${InboxListener.connected}:${TimerEngine.exact(this)}:${settings.enabled}:${last?.error.orEmpty()}"
                if(alerts.tag==signature) return@let
                alerts.tag=signature
                alerts.removeAllViews()
                if(!InboxListener.connected) quietAction(tr(R.string.design_listener_action),alerts,tint=palette.error) { openSystem(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                if(!TimerEngine.exact(this) && Build.VERSION.SDK_INT>=31) quietAction(tr(R.string.design_alarm_action),alerts,tint=palette.error) { openSystem(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }
                if(!settings.enabled) quietAction(tr(R.string.design_ai_disabled),alerts,tint=palette.secondary) { show(2) }
                if(last!=null && last.error.isNotEmpty()) quietAction(LocaleHelper.renderError(this,last.error),alerts,tint=palette.error) { show(1) }
            }
        }
    }
    private fun stateName(s: String)=mapOf("QUEUED" to tr(R.string.state_queued),"WAITING_RETRY" to tr(R.string.state_waiting_retry),"RETRY_ANALYZING" to tr(R.string.state_analyzing),"ANALYZING" to tr(R.string.state_analyzing),"READY" to tr(R.string.state_ready),"SENDING" to tr(R.string.state_sending),"DONE" to tr(R.string.state_done),"EMPTY" to tr(R.string.state_empty),"SEND_FAILED" to tr(R.string.state_send_failed),"FAILED" to tr(R.string.state_failed),"UNCERTAIN" to tr(R.string.state_uncertain))[s] ?: s
    private fun kindName(kind: String)=mapOf("private" to tr(R.string.kind_private),"group" to tr(R.string.kind_group),"message" to tr(R.string.kind_message),"mail" to tr(R.string.kind_mail),"sms" to tr(R.string.kind_sms),"call" to tr(R.string.kind_call),"missed_call" to tr(R.string.kind_missed_call))[kind] ?: tr(R.string.kind_unknown)
    private fun time(t: Long)=SimpleDateFormat(tr(R.string.date_pattern),Locale.forLanguageTag(settings.language.tag)).format(Date(t))
    private fun briefTime(at: Long): String = SimpleDateFormat("MM-dd HH:mm",Locale.forLanguageTag(settings.language.tag)).format(Date(at))
    private fun history() {
        quietAction(tr(R.string.design_filters),headerActions,"",palette.secondary) { show(3) }.apply {
            setCompoundDrawables(null,null,null,null); layoutParams=LinearLayout.LayoutParams(-2,-2)
            textSize=14f; minWidth=0
        }
        headerActions.addView(ImageButton(this).apply {
            contentDescription=tr(R.string.refresh)
            setImageDrawable(UiSymbols.drawable(this@MainActivity,"refresh",accent,21))
            setBackgroundColor(Color.TRANSPARENT); setOnClickListener { show(1) }
        },LinearLayout.LayoutParams(dp(48),dp(48)))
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
            val batches=db.batches()
            if(historyTab==0) {
            if(batches.isEmpty()) label(tr(R.string.history_empty),13f,parent=section)
            batches.forEach { b ->
                val c=card(section)
                if(b.message.isNotBlank()) label(b.message,17f,parent=c).apply {
                    setTextIsSelectable(true); setLineSpacing(dp(3).toFloat(),1f)
                }
                label("",13f,parent=c).text=coloredStatus("${briefTime(b.created)} · ${targetName(b.target)} · ",stateName(b.state),batchStateColor(b.state))
                if(b.instantKey.isNotEmpty()) label(tr(R.string.codes_record),12f,parent=c)
                if(b.error.isNotBlank()) label(LocaleHelper.renderError(this,b.error),14f,parent=c).setTextColor(palette.error)
                val unprocessed=b.state in setOf("QUEUED","WAITING_RETRY","FAILED")
                val records=if(unprocessed) db.visibleNotices(b.id) else db.notices(b.id)
                divider(c,2)
                quietAction(tr(R.string.design_details,records.size),c) { showNotices(Store(this).use { if(unprocessed) it.visibleNotices(b.id) else it.notices(b.id) },!unprocessed,b) }.apply {
                    textSize=13f; setTextColor(palette.secondary); setPadding(0,0,0,0); UiStyle.text(this)
                }
                if(b.state in setOf("FAILED","SEND_FAILED","UNCERTAIN") && (b.instantKey.isEmpty() || (settings.codesActive && VerificationCodes.fresh(b.created,System.currentTimeMillis())))) button(tr(R.string.retry_manual),c) {
                    val requested=settings.destination
                    val changing=requested!=b.target
                    val reason=if(b.state=="UNCERTAIN") tr(R.string.retry_uncertain_target,targetName(b.target)) else if(b.state=="SEND_FAILED") tr(R.string.retry_send) else tr(R.string.retry_analysis)
                    val route=if(changing) tr(R.string.retry_change_target,targetName(requested),targetName(b.target)) else tr(R.string.retry_same_target,targetName(b.target))
                    alert().setTitle(tr(R.string.retry_title)).setMessage(reason+"\n\n"+route)
                        .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.retry_confirm)) { _,_ -> BatchEngine.retry(this,b.id,if(changing) requested else null); show(1) }.show()
                }
            }
            } else {
                val notices=db.recent()
                if(notices.isEmpty()) label(tr(R.string.design_no_notifications),14f,parent=section)
                else {
                    val list=card(section).apply { setPadding(dp(16),dp(2),dp(12),dp(4)) }
                    notices.forEachIndexed { i,n ->
                        if(i>0) divider(list,0)
                        noticeRow(list,n,false)
                    }
                }
            }
        }
    }
    private fun noticeRow(c: LinearLayout,n: Notice,audit: Boolean) {
        val header=row(c)
        label(listOf(n.app,n.title).filter(String::isNotBlank).joinToString(" · "),14f,true,header).apply {
            layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(8) }
        }
        label(briefTime(n.at),12f,parent=header).layoutParams=LinearLayout.LayoutParams(-2,-2)
        quietAction("",header,"more") { filterNotice(n) }.apply {
            layoutParams=LinearLayout.LayoutParams(dp(48),dp(48)); setPadding(dp(14),dp(12),dp(14),dp(12))
            contentDescription=tr(R.string.filter_notice); tooltipText=contentDescription
        }
        label(n.body.ifBlank { tr(R.string.body_hidden) },16f,parent=c).apply {
            setPadding(0,0,dp(4),dp(16)); setTextIsSelectable(true); setLineSpacing(dp(2).toFloat(),1f)
        }
        if(audit && Store(this).use { it.isFiltered(n) }) label(tr(R.string.audit_filtered),12f,parent=c)
    }
    private fun showNotices(notices: List<Notice>,audit: Boolean=false,batch: Batch?=null) {
        val list=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(16)) }
        if(batch!=null) {
            label(tr(R.string.batch_detail_title,batch.id),18f,true,list)
            if(batch.roundId>0) label(tr(R.string.batch_focus_window,time(batch.roundStart),if(batch.roundEnd>0) time(batch.roundEnd) else tr(R.string.focus_window_open)),12f,parent=list)
            label("",13f,parent=list).text=coloredStatus(tr(R.string.batch_destination,targetName(batch.target))+" · ",stateName(batch.state),batchStateColor(batch.state))
            if(batch.message.isNotBlank()) label(batch.message,15f,parent=list)
            if(batch.error.isNotBlank()) label(LocaleHelper.renderError(this,batch.error),13f,parent=list).setTextColor(palette.error)
        }
        label(if(audit) tr(R.string.audit_help) else tr(R.string.unprocessed_help),12f,parent=list)
        notices.forEach { divider(list,0); noticeRow(list,it,audit) }
        noticeDialog=alert().setTitle(tr(R.string.batch_complete_records)).setView(ScrollView(this).apply { addView(list) }).setPositiveButton(tr(R.string.close),null).show()
    }
    private fun filterNotice(n: Notice) {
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
            alert().setTitle(tr(R.string.filter_save_title)).setMessage(scope+"\n\n"+tr(R.string.filter_effect_help))
                .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.filter_save)) { _,_ ->
                    Store(this).use { it.addFilter(kind,n.pkg,n.app,value) }; noticeDialog?.dismiss(); noticeDialog=null; toast(tr(R.string.filter_saved)); show(1)
                }.show()
        }.show()
    }
    private fun field(title: String,value: String,secret: Boolean=false,multiline: Boolean=false,parent: LinearLayout=content): EditText {
        label(title,14f,true,parent)
        return EditText(this).also { it.contentDescription=title; it.setText(value); it.textSize=14f; it.inputType=if(secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else if(multiline) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE else InputType.TYPE_CLASS_TEXT; it.setSingleLine(!multiline); if(secret) it.maskSecret(); UiStyle.field(it); parent.addView(it,LinearLayout.LayoutParams(-1,-2)) }
    }
    private fun preferences() {
        val generation=uiGeneration
        val languages=UiLanguage.entries.toList()
        label(tr(R.string.language_title),14f,true)
        val languagePicker=MintSpinner(this,listOf(tr(R.string.language_chinese),tr(R.string.language_english)),languages.indexOf(settings.language),tr(R.string.language_title))
        settingsPickers.add(languagePicker)
        content.addView(languagePicker,LinearLayout.LayoutParams(-1,-2))
        label(tr(R.string.appearance_title),14f,true)
        val appearances=AppearanceMode.entries.toList()
        val appearancePicker=MintSpinner(this,listOf(tr(R.string.appearance_system),tr(R.string.appearance_light),tr(R.string.appearance_dark)),appearances.indexOf(settings.appearance),tr(R.string.appearance_title)).apply { id=R.id.appearance_picker }
        settingsPickers.add(appearancePicker)
        content.addView(appearancePicker,LinearLayout.LayoutParams(-1,-2))
        val generalViews=(0 until content.childCount).map { content.getChildAt(it) }
        generalViews.forEach { content.removeView(it) }
        val retainedForm=savedForm
        val aiStart=content.childCount
        label(tr(R.string.design_ai_group),17f,true)
        var selected=retainedForm?.selected ?: settings.provider
        var selectedTarget=retainedForm?.destination ?: settings.destination
        var remoteLoaded=retainedForm?.remoteLoaded ?: (selectedTarget==DeliveryTarget.FEISHU)
        val drafts=retainedForm?.providers?.toMutableMap() ?: mutableMapOf()
        var keyError=false
        fun secret(read: ()->String): String = try { read() } catch(_: Exception) { keyError=true; "" }
        fun load(p: Provider): AiConfig = try { settings.config(p) } catch(_: Exception) {
            keyError=true; AiConfig(p,"",settings.providerEndpoint(p),settings.providerModel(p),settings.prompt)
        }
        val initial=drafts.getOrPut(selected) { load(selected) }
        label(tr(R.string.provider_label),13f)
        val providers=Provider.entries.toList()
        val picker=MintSpinner(this,providers.map { it.title },providers.indexOf(selected),tr(R.string.provider_label))
        settingsPickers.add(picker); content.addView(picker,LinearLayout.LayoutParams(-1,-2))
        val providerHint=label(tr(R.string.provider_form_hint,selected.title,settings.provider.title),12f).apply { visibility=if(selected==settings.provider) View.GONE else View.VISIBLE }
        val apiLabel=label(tr(R.string.api_key_label,selected.title),13f)
        val keyField=ApiKeyField(this,initial.key); apiKeyField=keyField
        val api=keyField.editText
        content.addView(keyField,LinearLayout.LayoutParams(-1,-2))
        val aiEnd=content.childCount
        val deliveryStart=content.childCount
        label(tr(R.string.design_reminders_group),17f,true)
        label(tr(R.string.delivery_label),13f)
        val targets=DeliveryTarget.entries.toList()
        val targetPicker=MintSpinner(this,targets.map { targetName(it) },targets.indexOf(selectedTarget),tr(R.string.delivery_label))
        settingsPickers.add(targetPicker); content.addView(targetPicker,LinearLayout.LayoutParams(-1,-2))
        val targetHint=label(tr(R.string.delivery_form_hint,targetName(selectedTarget),targetName(settings.destination)),12f).apply { visibility=if(selectedTarget==settings.destination) View.GONE else View.VISIBLE }
        val enabled=Switch(this).apply { UiStyle.toggle(this); text=tr(R.string.cloud_enable); isChecked=retainedForm?.enabled ?: settings.enabled; tag=retainedForm?.consent==true }; content.addView(enabled)
        enabled.setOnCheckedChangeListener { _,on ->
            if(on && !settings.enabled) alert().setTitle(tr(R.string.cloud_consent_title))
                .setMessage(tr(R.string.cloud_consent_text))
                .setPositiveButton(tr(R.string.cloud_consent_yes)) { _,_ -> enabled.tag=true }
                .setNegativeButton(tr(R.string.cancel)) { _,_ -> enabled.isChecked=false }.setOnCancelListener { enabled.isChecked=false }.show()
        }
        val remoteArea=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; visibility=if(selectedTarget==DeliveryTarget.FEISHU) View.VISIBLE else View.GONE }
        content.addView(remoteArea)
        val codes=Switch(this).apply { UiStyle.toggle(this); text=tr(R.string.codes_enable); isChecked=retainedForm?.forwardCodes ?: settings.forwardCodes }; remoteArea.addView(codes)
        
        val hook=field(tr(R.string.webhook_label),if(remoteLoaded) retainedForm?.webhook ?: secret { settings.webhook } else "",true,parent=remoteArea)
        
        val localArea=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; visibility=if(selectedTarget==DeliveryTarget.LOCAL) View.VISIBLE else View.GONE }
        content.addView(localArea)
        localStatusView=label("",14f,true,parent=localArea)
        divider(localArea,0)
        quietAction(tr(R.string.local_settings_title),localArea) { show(5) }
        refreshLocalStatus()
        val deliveryEnd=content.childCount
        val keyNotice=label(if(keyError) tr(R.string.key_unreadable) else "",12f).apply { visibility=if(keyError) View.VISIBLE else View.GONE }
        pageActions.visibility=View.VISIBLE
        button(tr(R.string.save_settings),pageActions,primary=true) {
            when {
                enabled.isChecked && api.text.isBlank() -> toast(tr(R.string.configure_ai_required))
                (enabled.isChecked || codes.isChecked) && selectedTarget==DeliveryTarget.FEISHU && !Network.validUrl(hook.text.toString().trim(),true) -> toast(tr(R.string.configure_required))
                enabled.isChecked && !settings.enabled && enabled.tag!=true -> toast(tr(R.string.consent_required))
                else -> try {
                    settings.saveBasic(selected,api.text.toString().trim(),hook.text.toString().trim(),enabled.isChecked,selectedTarget,codes.isChecked)
                    FocusWidgets.refresh(this)
                    providerHint.visibility=View.GONE
                    targetHint.visibility=View.GONE
                    toast(tr(R.string.basic_saved,selected.title))
                } catch(_: Exception) { settings.enabled=false; toast(tr(R.string.key_save_failed)) }
            }
        }
        val advanced=LinearLayout(this).apply { id=R.id.advanced_fields; orientation=LinearLayout.VERTICAL; visibility=if(retainedForm?.expanded==true) View.VISIBLE else View.GONE }
        fun toggleAction()=tr(if(advanced.visibility==View.VISIBLE) R.string.advanced_collapse else R.string.advanced_expand)
        val toggle=quietAction(tr(R.string.advanced_title),icon="down") {}.apply {
            id=R.id.advanced_toggle
            contentDescription=toggleAction()
        }
        val chevron=RotateDrawable().apply {
            drawable=toggle.compoundDrawables[2]
            toDegrees=180f
            level=if(advanced.visibility==View.VISIBLE) 10000 else 0
        }
        toggle.setCompoundDrawablesWithIntrinsicBounds(null,null,chevron,null)
        val turn=ObjectAnimator.ofInt(chevron,"level",0,10000).apply { duration=220; interpolator=UiMotion.glide }
        toggle.setOnClickListener {
            UiMotion.changeLayout(content) {
                advanced.visibility=if(advanced.visibility==View.GONE) View.VISIBLE else View.GONE
                toggle.contentDescription=toggleAction()
            }
            turn.cancel()
            val end=if(advanced.visibility==View.VISIBLE) 10000 else 0
            if(ValueAnimator.areAnimatorsEnabled()) {
                turn.setIntValues(chevron.level,end)
                turn.start()
            } else chevron.level=end
        }
        content.addView(advanced)
        label(tr(R.string.advanced_help),12f,parent=advanced)
        val endpoint=field(tr(R.string.endpoint_label),initial.endpoint,parent=advanced)
        val model=field(tr(R.string.model_label),initial.model,parent=advanced)
        val signingArea=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; visibility=if(selectedTarget==DeliveryTarget.FEISHU) View.VISIBLE else View.GONE }
        advanced.addView(signingArea)
        val sign=field(tr(R.string.signing_label),if(remoteLoaded) retainedForm?.signingKey ?: secret { settings.signingKey } else "",true,parent=signingArea)
        label(tr(R.string.signing_help),12f,parent=signingArea)
        val prompt=field(tr(R.string.prompt_label),retainedForm?.prompt ?: settings.prompt,multiline=true,parent=advanced)
        button(tr(R.string.save_advanced),advanced) {
            when {
                !Network.validUrl(endpoint.text.toString().trim()) -> toast(tr(R.string.endpoint_invalid))
                model.text.isBlank() -> toast(tr(R.string.error_model_required))
                else -> try {
                    settings.saveAdvanced(selected,endpoint.text.toString().trim(),model.text.toString().trim(),sign.text.toString().trim(),prompt.text.toString(),selectedTarget)
                    toast(tr(R.string.advanced_saved,selected.title,settings.provider.title))
                } catch(_: Exception) { toast(tr(R.string.advanced_failed)) }
            }
        }
        // Install after all fields exist. Repeated asynchronous initial selection is a no-op.
        picker.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?,view: View?,position: Int,id: Long) {
                if(generation!=uiGeneration || position!=picker.selectedItemPosition) return
                val next=providers[position]
                if(next==selected) return
                drafts[selected]=AiConfig(selected,api.text.toString(),endpoint.text.toString(),model.text.toString(),prompt.text.toString())
                selected=next
                val draft=drafts.getOrPut(next) { load(next) }
                keyField.conceal(); apiLabel.text=tr(R.string.api_key_label,next.title); api.setText(draft.key); endpoint.setText(draft.endpoint); model.setText(draft.model)
                providerHint.text=tr(R.string.provider_form_hint,next.title,settings.provider.title)
                providerHint.visibility=if(next==settings.provider) View.GONE else View.VISIBLE
                if(keyError) { keyNotice.text=tr(R.string.provider_key_unreadable); keyNotice.visibility=View.VISIBLE }
            }
        }
        targetPicker.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?,view: View?,position: Int,id: Long) {
                if(generation!=uiGeneration || position!=targetPicker.selectedItemPosition || targets[position]==selectedTarget) return
                selectedTarget=targets[position]
                if(selectedTarget==DeliveryTarget.FEISHU && !remoteLoaded) {
                    hook.setText(secret { settings.webhook }); sign.setText(secret { settings.signingKey }); remoteLoaded=true
                    if(keyError) { keyNotice.text=tr(R.string.key_unreadable); keyNotice.visibility=View.VISIBLE }
                }
                UiMotion.changeLayout(content) {
                    remoteArea.visibility=if(selectedTarget==DeliveryTarget.FEISHU) View.VISIBLE else View.GONE
                    signingArea.visibility=remoteArea.visibility
                    localArea.visibility=if(selectedTarget==DeliveryTarget.LOCAL) View.VISIBLE else View.GONE
                    targetHint.text=tr(R.string.delivery_form_hint,targetName(selectedTarget),targetName(settings.destination))
                    targetHint.visibility=if(selectedTarget==settings.destination) View.GONE else View.VISIBLE
                    refreshLocalStatus()
                }
            }
        }
        captureForm={
            val saved=drafts.toMutableMap()
            saved[selected]=AiConfig(selected,api.text.toString(),endpoint.text.toString(),model.text.toString(),prompt.text.toString(),settings.language)
            SettingsDraft(selected,saved,hook.text.toString(),sign.text.toString(),prompt.text.toString(),enabled.isChecked,enabled.tag==true,advanced.visibility==View.VISIBLE,selectedTarget,remoteLoaded,codes.isChecked)
        }
        appearancePicker.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?,view: View?,position: Int,id: Long) {
                if(generation!=uiGeneration || position!=appearancePicker.selectedItemPosition || appearances[position]==settings.appearance) return
                savedForm=captureForm?.invoke()
                settings.appearance=appearances[position]
                refreshLanguage(settings.language,force=true)
                FocusWidgets.refresh(this@MainActivity)
            }
        }
        languagePicker.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?,view: View?,position: Int,id: Long) {
                if(generation!=uiGeneration || position!=languagePicker.selectedItemPosition || languages[position]==settings.language) return
                savedForm=captureForm?.invoke()
                LocaleHelper.change(this@MainActivity,languages[position])
                refreshLanguage(languages[position])
            }
        }
        // Group existing controls without replacing their listeners, drafts or save semantics.
        val aiViews=(aiStart until aiEnd).map { content.getChildAt(it) }
        val deliveryViews=(deliveryStart until deliveryEnd).map { content.getChildAt(it) }
        fun group(views: List<View>,index: Int): LinearLayout {
            val section=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL; setPadding(dp(18),dp(14),dp(18),dp(14))
                background=GradientDrawable().apply { setColor(palette.surface); cornerRadius=dp(20).toFloat() }
            }
            views.forEach { content.removeView(it); section.addView(it) }
            content.addView(section,index,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(14); bottomMargin=dp(6) })
            return section
        }
        val aiGroup=group(aiViews,aiStart)
        val deliveryIndex=content.indexOfChild(deliveryViews.first())
        val deliveryGroup=group(deliveryViews,deliveryIndex)
        deliveryGroup.removeView(enabled); aiGroup.addView(enabled)
        enabled.minimumHeight=dp(48); enabled.textSize=14f
        content.removeView(toggle); content.removeView(advanced)
        divider(aiGroup); aiGroup.addView(toggle); aiGroup.addView(advanced)
        val general=card(); label(tr(R.string.design_general_group),17f,true,general)
        generalViews.forEachIndexed { i,view -> if(i==2) divider(general); general.addView(view) }
        val management=card(); label(tr(R.string.management_title),17f,true,management)
        quietAction(tr(R.string.background_title),management) { show(4) }
        divider(management,0)
        quietAction(tr(R.string.filters_title),management) { show(3) }
        label(tr(R.string.retention_help),12f)
        button(tr(R.string.delete_records)) {
            alert().setTitle(tr(R.string.delete_records_title)).setMessage(tr(R.string.delete_records_help))
                .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.delete)) { _,_ -> toast(if(Store(this).use { it.clear() }) tr(R.string.records_deleted) else tr(R.string.records_busy)) }.show()
        }
        button(tr(R.string.delete_keys)) { alert().setTitle(tr(R.string.delete_keys_title)).setMessage(tr(R.string.delete_keys_help))
            .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.delete)) { _,_ -> settings.clearSecrets(); captureForm=null; savedForm=null; show(2) }.show() }
        recentTaskPreference()
    }
    private fun filtersPage() {
        subpage(tr(R.string.filters_title))
        label(tr(R.string.filters_intro),13f)
        label(tr(R.string.filters_help),12f)
        button(tr(R.string.exclude_choose_app)) {
            val apps=Store(this).use { it.apps() }
            if(apps.isEmpty()) toast(tr(R.string.no_apps))
            else alert().setTitle(tr(R.string.choose_app_title)).setItems(apps.map { it.second }.toTypedArray()) { _,i ->
                alert().setTitle(tr(R.string.exclude_app_title,apps[i].second)).setMessage(tr(R.string.exclude_app_help))
                    .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.exclude)) { _,_ -> Store(this).use { it.addFilter("app",apps[i].first,apps[i].second) }; show(3) }.show()
            }.show()
        }
        val rules=Store(this).use { it.filters() }
        if(rules.isEmpty()) label(tr(R.string.no_filters),14f)
        rules.forEach { rule ->
            val c=card(); label(rule.app,17f,true,c)
            label(when(rule.kind) { "app" -> tr(R.string.filter_kind_app); "body" -> tr(R.string.filter_kind_body); else -> tr(R.string.filter_kind_channel) },14f,true,c)
            if(rule.kind!="app") label(rule.value.ifBlank { tr(R.string.body_empty) },13f,parent=c)
            button(tr(R.string.filter_remove),c) { Store(this).use { it.removeFilter(rule.id) }; toast(tr(R.string.filter_removed)); show(3) }
        }
    }
    private fun backgroundPage() {
        subpage(tr(R.string.background_title))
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

        val component=ComponentName(this,InboxListener::class.java)
        val authorized=if(Build.VERSION.SDK_INT>=27) getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
            else AndroidSettings.Secure.getString(contentResolver,"enabled_notification_listeners").orEmpty().split(":").contains(component.flattenToString())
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
    private fun targetName(target: DeliveryTarget) = tr(if(target==DeliveryTarget.LOCAL) R.string.delivery_local else R.string.delivery_feishu)
    private fun refreshLocalStatus() {
        val state=LocalNotifier.status(this)
        localStatusView?.apply {
            if(page==0) visibility=if(state==LocalNoticeStatus.READY) View.GONE else View.VISIBLE
            text=tr(when(state) {
                LocalNoticeStatus.READY -> R.string.local_status_ready
                LocalNoticeStatus.PERMISSION_MISSING -> if(page==5) R.string.local_status_permission else R.string.design_local_permission
                LocalNoticeStatus.APP_BLOCKED -> if(page==5) R.string.local_status_app else R.string.design_local_app
                LocalNoticeStatus.CHANNEL_BLOCKED -> if(page==5) R.string.local_status_channel else R.string.design_local_channel
            })
            setTextColor(availabilityColor(state==LocalNoticeStatus.READY))
            UiStyle.text(this,if(state==LocalNoticeStatus.READY) 400 else 500)
            if(page!=5 && state!=LocalNoticeStatus.READY) {
                minimumHeight=dp(48); gravity=Gravity.CENTER_VERTICAL
                setCompoundDrawables(null,null,UiSymbols.drawable(this@MainActivity,"arrow",palette.error,20),null)
                setOnClickListener { show(5) }
                contentDescription=text.toString()+" · "+tr(R.string.design_open_permission)
            } else { setCompoundDrawables(null,null,null,null); setOnClickListener(null); isClickable=false; minimumHeight=0; contentDescription=null }
        }
    }
    private fun localNotificationPage() {
        subpage(tr(R.string.local_settings_title))
        localStatusView=label("",14f)
        refreshLocalStatus()
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            button(tr(R.string.local_permission_button),primary=true) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),701) }
        button(tr(R.string.local_app_settings)) { openSystem(LocalNotifier.appSettings(this)) }
        button(tr(R.string.local_channel_settings)) { openSystem(LocalNotifier.channelSettings(this)) }
        button(tr(R.string.local_test_button)) {
            try { LocalNotifier.sendTest(this); toast(tr(R.string.local_test_sent)) }
            catch(e: AppFailure) { toast(LocaleHelper.renderError(this,e.code.encoded(e.number))) }
            catch(_: Exception) { toast(tr(R.string.error_local_send_failed)) }
        }
        val dnd=card(); label(tr(R.string.local_dnd_title),17f,true,dnd)
        label(tr(R.string.local_dnd_help,tr(R.string.app_name)),14f,parent=dnd)
        button(tr(R.string.local_dnd_settings),dnd) {
            if(!LocalNotifier.openDndSettings { startActivity(it) }) toast(tr(R.string.local_dnd_missing))
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int,permissions: Array<out String>,grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults)
        if(requestCode==701) { if(page==5) show(5) else refreshLocalStatus() }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleNotificationIntent(intent) }
    private fun handleNotificationIntent(incoming: Intent?) {
        if(incoming?.action==FocusWidgets.OPEN_ACTION) {
            val page=incoming.getIntExtra("widget_page",0).coerceIn(0,2)
            setIntent(Intent(this,MainActivity::class.java))
            noticeDialog?.dismiss()
            show(page)
            return
        }
        val id=LocalNotifier.batchFromIntent(incoming) ?: return
        setIntent(Intent(this,MainActivity::class.java))
        noticeDialog?.dismiss(); show(1)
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
    private fun alert(): AlertDialog.Builder = object: MintDialogBuilder(this) {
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
    private fun refreshLanguage(language: UiLanguage,configuration: Configuration=baseContext.resources.configuration,force: Boolean=false) {
        val oldNight=appliedNight
        updateResources(language,configuration)
        applyWindowColors()
        if(appliedLanguage==language && oldNight==appliedNight && !force) return
        appliedLanguage=language
        rememberScroll()
        if(page==2) savedForm=captureForm?.invoke() ?: savedForm
        captureForm=null; clearPickers(); dismissPageDialogs(); uiGeneration++
        pageTransition.clear(); pageScroll=null
        createChrome(); show(page)
    }
    private fun openSystem(intent: Intent) {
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
    override fun onBackPressed() { if(page>=3) show(2) else super.onBackPressed() }
    private fun toast(message: String)=Toast.makeText(this,message,Toast.LENGTH_LONG).show()
}
