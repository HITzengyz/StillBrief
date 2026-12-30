package com.focusinbox.app

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.View
import android.widget.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CompactWidgetTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext
    private fun dp(value: Int)=(value*c.resources.displayMetrics.density).toInt()
    private fun waitFor(message: String,condition: ()->Boolean) {
        val deadline=SystemClock.uptimeMillis()+5000
        while(SystemClock.uptimeMillis()<deadline) {
            if(condition()) return
            SystemClock.sleep(40)
        }
        assertTrue(message,condition())
    }
    private fun measure(view: View,width: Int,height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(dp(width),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(dp(height),View.MeasureSpec.EXACTLY))
        view.layout(0,0,dp(width),dp(height))
    }
    @Test fun coldCompactLayoutNeverShowsAnUnconfiguredDuration() {
        ins.runOnMainSync {
            for (layout in listOf(R.layout.widget_compact, R.layout.widget_compact_light, R.layout.widget_compact_dark)) {
                val view=android.view.LayoutInflater.from(c).inflate(layout,FrameLayout(c),false)
                assertTrue(view.findViewById<TextView>(R.id.widget_time_static).text.isEmpty())
            }
        }
    }
    @Suppress("DEPRECATION")
    private fun timerServiceRunning(): Boolean =
        c.getSystemService(android.app.ActivityManager::class.java).getRunningServices(Int.MAX_VALUE)
            .any { it.service.className==WidgetTimerService::class.java.name && it.foreground }

    @Test fun compactTextFitsTwoCellsInBothLanguagesAndNeverTicksBelowZero() {
        val settings=Settings(c); val language=settings.language
        val activity=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val now=System.currentTimeMillis()
        val base=WidgetState("RUNNING",7,now+35*60_000L,10_800_000L,180,true,1,false,true)
        try {
            for(lang in UiLanguage.entries) {
                ins.runOnMainSync { LocaleHelper.change(activity,lang); activity.refreshLanguage(lang) }
                ins.waitForIdleSync()
                for(width in listOf(130,164,200)) for(height in listOf(48,64)) for(state in listOf(
                    base,base.copy(end=now-60*60_000),base.copy(timerState="PAUSED"),base.copy(timerState="IDLE"),
                    base.copy(busy=true),base.copy(lastState="FAILED"),base.copy(lastState="SEND_FAILED"),
                    base.copy(lastState="UNCERTAIN"),base.copy(lastState="WAITING_RETRY"),
                    base.copy(lastState="GAP"),base.copy(ready=false),base.copy(timerState="IDLE",ready=false),
                    base.copy(access=WidgetAccess.MISSING),base.copy(access=WidgetAccess.DISCONNECTED),
                    base.copy(timerState="IDLE",access=WidgetAccess.MISSING))) {
                    ins.runOnMainSync {
                        val remote=FocusWidgets.renderCompact(c,126,state,now)
                        val view=remote.apply(activity,FrameLayout(activity))
                        activity.setContentView(view); measure(view,width,height)
                        val button=view.findViewById<Button>(R.id.widget_primary)
                        assertTrue(button.width>=dp(48)); assertTrue(button.height>=dp(48))
                        val expected=when {
                            state.timerState=="RUNNING" -> R.string.compact_end
                            state.timerState=="PAUSED" -> R.string.quick_resume
                            state.access==WidgetAccess.MISSING -> R.string.widget_grant
                            !state.ready -> R.string.compact_setup
                            else -> R.string.widget_start
                        }
                        assertEquals(activity.getString(expected),button.text.toString())
                        for(id in listOf(R.id.widget_time_static,R.id.widget_status,R.id.widget_primary)) {
                            val label=view.findViewById<TextView>(id)
                            assertTrue("$lang $width x $height '${label.text}' width",label.paint.measureText(label.text.toString())<=label.width-label.compoundPaddingLeft-label.compoundPaddingRight+0.5f)
                            assertTrue("${label.text} height",label.lineHeight<=label.height)
                            assertEquals(1,label.lineCount)
                        }
                        val time=view.findViewById<TextView>(R.id.widget_time_static)
                        val digits=when {
                            state.timerState!="RUNNING" -> "180:00"
                            state.end<=now -> "00:00"
                            else -> "35:00"
                        }
                        assertEquals(digits,time.text.toString())
                    }
                }
            }
        } finally { ins.runOnMainSync { LocaleHelper.change(activity,language); activity.finish() } }
    }
    @Test fun compactHostStartsResumesAndEndsWithAnalysisWithoutOpeningApp() = withWidgetListener {
        val settings=Settings(c); val saved=settings.snapshot(); val minutes=settings.minutes; val mode=settings.focusMode
        TimerEngine.rest(c); Store(c).use { it.clear() }
        settings.saveBasic(Provider.DEEPSEEK,"compact-test-only","https://open.feishu.cn/open-apis/bot/v2/hook/compact-test-only",true,DeliveryTarget.FEISHU)
        settings.minutes=35; settings.focusMode=FocusMode.LOOP
        val activity=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val host=AppWidgetHost(c,2640); val manager=AppWidgetManager.getInstance(c)
        val ids=mutableListOf<Int>(); val views=mutableListOf<AppWidgetHostView>()
        val marker=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
        fun click(resource: Int) {
            waitFor("Click the bound ${c.getString(resource)} button") {
                var sent = false
                ins.runOnMainSync {
                    val button = views[0].findViewById<Button>(R.id.widget_primary)
                    if (button?.text == LocaleHelper.wrap(c).getString(resource) && button.hasOnClickListeners())
                        sent = button.performClick()
                }
                sent
            }
        }
        fun waitLabel(resource: Int) {
            waitFor("Compact host must receive live button binding") {
                var matches=false
                ins.runOnMainSync {
                    val button=views[0].findViewById<Button>(R.id.widget_primary)
                    matches=button?.text==LocaleHelper.wrap(c).getString(resource) && button.hasOnClickListeners()
                }
                matches
            }
        }
        try {
            ins.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
            for(type in listOf(FocusCompactWidget::class.java,FocusWideWidget::class.java,FocusSquareWidget::class.java)) {
                val info=manager.installedProviders.first { it.provider==ComponentName(c,type) }
                if(type==FocusCompactWidget::class.java) { assertEquals(2,info.targetCellWidth); assertEquals(1,info.targetCellHeight) }
                val id=host.allocateAppWidgetId(); ids.add(id)
                assertTrue(manager.bindAppWidgetIdIfAllowed(id,info.provider))
                ins.runOnMainSync {
                    val view=host.createView(activity,id,info); views.add(view)
                    marker.addView(view,LinearLayout.LayoutParams(dp(if(type==FocusCompactWidget::class.java) 180 else 300),dp(80)))
                }
            }
            ins.runOnMainSync { activity.setContentView(marker); host.startListening() }
            FocusWidgets.updateAll(c); click(R.string.widget_start)
            waitFor("Start runs on the host") { Store(c).use { it.timer().state=="RUNNING" } }
            val first=Store(c).use { it.timer() }
            assertEquals(35*60_000L,first.interval); assertEquals(FocusMode.LOOP,first.mode)
            waitLabel(R.string.compact_end)
            waitFor("Running desktop countdown owns a foreground service") { timerServiceRunning() }
            fun displayedTimes(): List<String?> {
                var digits = emptyList<String?>()
                ins.runOnMainSync { digits = views.map { it.findViewById<TextView>(R.id.widget_time_static)?.text?.toString() } }
                return digits
            }
            waitFor("All three widgets must count down without another action") {
                val digits = displayedTimes()
                digits.distinct().size == 1 && digits.first() in setOf("34:59","34:58","34:57")
            }
            // A partial digit update must not replay the entrance animation on every tick.
            val beforeTick=displayedTimes()
            waitFor("One more digit update") { displayedTimes().zip(beforeTick).all { (a,b) -> a!=null && a!=b } }
            ins.runOnMainSync {
                for(view in views) {
                    val panel=view.findViewById<android.widget.ViewFlipper>(R.id.widget_root).currentView
                    assertTrue("Only a state change may animate",panel.animation?.hasEnded()!=false)
                }
            }
            TimerEngine.pause(c)
            waitLabel(R.string.quick_resume)
            waitFor("Pausing releases the display service") { !timerServiceRunning() }
            val pausedDigits = WidgetState.time(Store(c).use { it.timer().remaining })
            waitFor("Paused widgets show the same remainder") { displayedTimes().all { it == pausedDigits } }
            SystemClock.sleep(1200)
            assertTrue(displayedTimes().all { it == pausedDigits })
            click(R.string.quick_resume)
            waitFor("Resume continues the same round") { Store(c).use { it.timer().state=="RUNNING" && it.timer().roundId==first.roundId } }
            waitLabel(R.string.compact_end)
            waitFor("Resuming restores the display service") { timerServiceRunning() }
            val resumed=Store(c).use { it.timer() }
            waitFor("All three widgets resume from the saved remainder") {
                val digits = displayedTimes()
                val expected = WidgetState.time(resumed.end - System.currentTimeMillis())
                expected != pausedDigits && digits.all { it == expected }
            }
            Store(c).use { assertTrue(it.collect(Notice(key="compact-noise",pkg="android",app="Android",title="2台设备",body="正在共享WLAN网络",at=System.currentTimeMillis(),kind="unknown"))) }
            SystemClock.sleep(WidgetTapGuard.WINDOW_MS)
            click(R.string.compact_end)
            waitFor("End analyzes collected noise locally and stops the loop") {
                Store(c).use { it.timer().state=="IDLE" && it.batches().any { b -> b.state=="EMPTY" } }
            }
            waitLabel(R.string.widget_start)
            waitFor("Ending releases the display service") { !timerServiceRunning() }
            waitFor("Other widgets receive the stopped state") {
                var stopped=false
                ins.runOnMainSync { stopped=views[1].findViewById<Button>(R.id.widget_primary)?.text==LocaleHelper.wrap(c).getString(R.string.widget_start) }
                stopped
            }
            SystemClock.sleep(WidgetTapGuard.WINDOW_MS)
            click(R.string.widget_start); waitFor("Start next round") { Store(c).use { it.timer().state=="RUNNING" } }
            val next=Store(c).use { it.timer() }
            FocusWidgets.perform(c,WidgetAction.END,resumed.token)
            assertEquals(next,Store(c).use { it.timer() })
            ins.waitForIdleSync(); assertTrue(marker.isAttachedToWindow); assertFalse(activity.isFinishing)
        } finally {
            host.stopListening(); ids.forEach { host.deleteAppWidgetId(it) }; host.deleteHost()
            ins.uiAutomation.dropShellPermissionIdentity(); TimerEngine.rest(c)
            settings.saveBasic(saved.ai.provider,saved.ai.key,saved.webhook,saved.enabled,saved.target)
            settings.minutes=minutes; settings.focusMode=mode
            ins.runOnMainSync { activity.finish() }
        }
    }
    @Test fun compactCountdownAdvancesLoopAndEndsSingleWhenAlarmIsLate() {
        TimerEngine.rest(c)
        val host = AppWidgetHost(c, 2650)
        val manager = AppWidgetManager.getInstance(c)
        val id = host.allocateAppWidgetId()
        ins.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
        try {
            val provider = ComponentName(c, FocusCompactWidget::class.java)
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, provider))
            lateinit var view: AppWidgetHostView
            ins.runOnMainSync {
                view = host.createView(c, id, manager.getAppWidgetInfo(id))
                host.startListening()
            }
            fun displayed(): String? {
                var value: String? = null
                ins.runOnMainSync { value = view.findViewById<TextView>(R.id.widget_time_static)?.text?.toString() }
                return value
            }
            FocusWidgets.updateAll(c)
            waitFor("Widget must be bound") { displayed() != null }
            for (mode in listOf(FocusMode.LOOP, FocusMode.SINGLE)) {
                // Seed a real round with two seconds left without scheduling a system alarm.
                val round = synchronized(TimerEngine) {
                    Store(c).use { db ->
                        db.stopFocus()
                        db.startFocus(1, mode, System.currentTimeMillis() - 58_000)
                    }.also { FocusWidgets.updateAll(c) }
                }
                waitFor("Show the final seconds") { displayed() in setOf("00:02", "00:01") }
                if (mode == FocusMode.LOOP) {
                    waitFor("Show seconds remaining in the next round") {
                        val next = Store(c).use { it.timer() }
                        next.start == round.end && displayed() in setOf("01:00", "00:59", "00:58")
                    }
                } else {
                    waitFor("Single round stops and shows the default duration") {
                        Store(c).use { it.timer().state == "IDLE" } &&
                            displayed() == WidgetState.time(Settings(c).minutes * 60_000L)
                    }
                }
            }
        } finally {
            host.stopListening()
            host.deleteAppWidgetId(id)
            host.deleteHost()
            ins.uiAutomation.dropShellPermissionIdentity()
            TimerEngine.rest(c)
        }
    }

    @Test fun captureActualCompactRemoteViewsInLightAndDark() {
        val settings=Settings(c); val language=settings.language; val appearance=settings.appearance
        val activity=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        try {
            ins.runOnMainSync { LocaleHelper.change(activity,UiLanguage.CHINESE) }
            val now=java.util.Calendar.getInstance().apply { set(2026,11,4,11,0,0); set(java.util.Calendar.MILLISECOND,0) }.timeInMillis
            for(mode in listOf(AppearanceMode.LIGHT,AppearanceMode.DARK)) {
                settings.appearance=mode
                ins.runOnMainSync {
                    val dark=mode==AppearanceMode.DARK
                    val column=LinearLayout(activity).apply {
                        orientation=LinearLayout.VERTICAL; setPadding(dp(24),dp(24),dp(24),dp(24))
                        setBackgroundColor(Color.parseColor(if(dark) "#0b0b0a" else "#f5f5f3"))
                    }
                    column.addView(TextView(activity).apply { text="息间 · 2×1 紧凑专注"; textSize=20f; setTextColor(Color.parseColor(if(dark) "#e8e7e3" else "#262c28")) })
                    val idle=WidgetState("IDLE",7,0,0,35,true,0,false,true)
                    val rows=listOf("未开始" to idle,"专注中 · 剩余时间" to idle.copy(timerState="RUNNING",end=now+34*60_000L+58_000L),"已暂停" to idle.copy(timerState="PAUSED",remaining=20*60_000L))
                    for((label,state) in rows) {
                        column.addView(TextView(activity).apply { text=label; textSize=12f; setTextColor(Color.parseColor(if(dark) "#b5b9b3" else "#666d65")); setPadding(0,dp(20),0,dp(6)) })
                        val view=FocusWidgets.renderCompact(c,126,state,now).apply(activity,column)
                        column.addView(view,LinearLayout.LayoutParams(dp(164),dp(64)))
                    }
                    measure(column,248,430)
                    val bitmap=Bitmap.createBitmap(column.width,column.height,Bitmap.Config.ARGB_8888)
                    column.draw(Canvas(bitmap))
                    File(c.getExternalFilesDir(null),"compact-${mode.name.lowercase()}.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
                    bitmap.recycle()
                }
            }
        } finally { settings.appearance=appearance; ins.runOnMainSync { LocaleHelper.change(activity,language); activity.finish() } }
    }
}
