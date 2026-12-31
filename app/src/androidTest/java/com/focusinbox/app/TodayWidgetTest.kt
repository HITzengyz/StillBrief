package com.focusinbox.app

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class TodayWidgetTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext

    @Test fun taskHasPriorityAndTomorrowIsDated() {
        val day=LocalDate.of(2026,12,31)
        val now=day.zero()+500*60000L
        val current=DatedSlot(day,Slot("thesis",480,540,"Revise chapter"))
        val next=DatedSlot(day.plusDays(1),Slot("rest",540,600,"Coffee"))
        val agenda=Agenda(current,next)
        val actual=TaskLog("read",now,label="Read a paper")
        val book=TimeBook(days=mapOf(day to TaskDay(emptyMap(),logs=listOf(actual))))
        val reader=todayText(c,book,agenda,now)
        assertEquals(actual.label,reader.title)
        assertTrue(reader.detail.contains(current.slot.title))
        val planned=todayText(c,TimeBook(),agenda,now)
        assertEquals(current.slot.title,planned.title)
        assertTrue(planned.detail.contains("01-01") && planned.detail.contains("09:00") && planned.detail.contains("Coffee"))
        val future=todayText(c,TimeBook(),Agenda(null,next),now)
        assertEquals(next.slot.title,future.title)
        assertTrue(future.detail.contains("01-01"))
        assertEquals(c.getString(R.string.ag_empty),todayText(c,TimeBook(),Agenda(null,null),now).title)
    }

    @Test fun timerFitsAndPausedControlsReplaceRunningOnes() {
        val now=System.currentTimeMillis()
        val base=WidgetState("RUNNING",7,now+10800000L,10800000L,180,true,3,false,true)
        val config=Settings(c)
        val old=config.language
        try {
            for(language in UiLanguage.entries) {
                config.language=language
                val local=LocaleHelper.wrap(c)
                val today=TodayText(local.getString(R.string.widget_today_sample),local.getString(R.string.widget_today_next))
                ins.runOnMainSync {
                    for((width,height) in listOf(250 to 110,336 to 148,250 to 216,304 to 272)) for(panel in listOf(WidgetPanel.THEME,WidgetPanel.SOLID)) {
                        val look=WidgetLook(WidgetStyle.PROGRESS,panel)
                        fun build(state: WidgetState)=FocusWidgets.render(c,340,true,state,now,look=look,today=today,tall=height>=216)
                        val v=build(base).apply(c,FrameLayout(c))
                        fun size(dp: Int)=View.MeasureSpec.makeMeasureSpec((dp*c.resources.displayMetrics.density).toInt(),View.MeasureSpec.EXACTLY)
                        fun place() {
                            v.measure(size(width),size(height))
                            v.layout(0,0,v.measuredWidth,v.measuredHeight)
                        }
                        place()
                        val timer=v.findViewById<TextView>(R.id.widget_time_static)
                        assertEquals("180:00",timer.text.toString())
                        assertTrue("Timer must fit",timer.paint.measureText(timer.text.toString())<=timer.width && timer.lineHeight<=timer.height)
                        assertEquals(today.title,v.findViewById<TextView>(R.id.today_title).text)
                        val pause=v.findViewById<TextView>(R.id.today_pause)
                        for(button in listOf(pause,v.findViewById(R.id.widget_primary),v.findViewById(R.id.widget_secondary))) {
                            assertTrue("Action must fit",button.paint.measureText(button.text.toString())<=button.width-button.paddingLeft-button.paddingRight)
                        }
                        if(panel==WidgetPanel.SOLID) assertEquals(c.getColor(R.color.sb_dark_accent),pause.currentTextColor)
                        assertEquals(View.VISIBLE,pause.visibility)
                        assertEquals(View.VISIBLE,v.findViewById<View>(R.id.widget_progress).visibility)
                        if(width in listOf(336,304) && language==UiLanguage.CHINESE) {
                            build(base.copy(minutes=35,end=now+18*60000+42000,span=35*60000)).reapply(c,v)
                            place()
                            val image=Bitmap.createBitmap(v.width,v.height,Bitmap.Config.ARGB_8888)
                            v.draw(Canvas(image))
                            val prefix=if(height>=216) "today-tall" else "today"
                            File(c.getExternalFilesDir(null),"$prefix-$panel.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG,100,it) }
                            image.recycle()
                        }
                        build(base.copy(timerState="PAUSED")).reapply(c,v)
                        assertEquals(View.GONE,pause.visibility)
                        assertEquals(local.getString(R.string.widget_resume),v.findViewById<TextView>(R.id.widget_primary).text)
                        build(base.copy(timerState="IDLE")).reapply(c,v)
                        assertEquals(View.GONE,v.findViewById<View>(R.id.widget_secondary).visibility)
                        assertEquals(View.GONE,v.findViewById<View>(R.id.widget_progress).visibility)
                    }
                }
            }
        } finally { config.language=old }
    }

    @Test fun launcherButtonsControlTheSharedTimer() = withWidgetListener {
        val settings=Settings(c)
        val old=settings.snapshot()
        val originalTask=Store(c).use { it.book(dayOf(System.currentTimeMillis())).current }
        val host=AppWidgetHost(c,2501)
        val manager=AppWidgetManager.getInstance(c)
        val id=host.allocateAppWidgetId()
        try {
            TimerEngine.rest(c)
            settings.saveBasic(Provider.DEEPSEEK,"preview-only","https://open.feishu.cn/open-apis/bot/v2/hook/preview-only",true,DeliveryTarget.FEISHU)
            ins.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
            val component=ComponentName(c,FocusTodayWidget::class.java)
            assertTrue(manager.bindAppWidgetIdIfAllowed(id,component))
            lateinit var view: View
            ins.runOnMainSync {
                view=host.createView(c,id,manager.getAppWidgetInfo(id))
                host.startListening()
            }
            FocusWidgets.updateAll(c)
            fun tap(button: Int,expected: String) {
                val until=SystemClock.uptimeMillis()+5000
                while(view.findViewById<View>(button)?.visibility!=View.VISIBLE && SystemClock.uptimeMillis()<until) SystemClock.sleep(40)
                ins.runOnMainSync { assertTrue(view.findViewById<View>(button).performClick()) }
                while(FocusWidgets.snapshot(c).timerState!=expected && SystemClock.uptimeMillis()<until) SystemClock.sleep(40)
                assertEquals(expected,FocusWidgets.snapshot(c).timerState)
                SystemClock.sleep(WidgetTapGuard.WINDOW_MS+100)
                ins.waitForIdleSync()
            }
            tap(R.id.widget_primary,"RUNNING")
            fun resize(height: Int,centered: Boolean) {
                manager.updateAppWidgetOptions(id,Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT,height)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT,height)
                })
                FocusWidgets.updateAll(c)
                val until=SystemClock.uptimeMillis()+5000
                var initial=""
                var ticked=false
                while(!ticked && SystemClock.uptimeMillis()<until) {
                    ins.runOnMainSync {
                        val clock=view.findViewById<TextView>(R.id.widget_time_static)
                        if(clock!=null && ((clock.gravity and Gravity.HORIZONTAL_GRAVITY_MASK)==Gravity.CENTER_HORIZONTAL)==centered) {
                            val digits=clock.text.toString()
                            if(initial.isEmpty()) initial=digits else if(digits!=initial) ticked=true
                        }
                    }
                    SystemClock.sleep(50)
                }
                assertTrue("The countdown must keep ticking after resizing to $height dp",ticked)
            }
            resize(260,true)
            resize(148,false)
            tap(R.id.today_pause,"PAUSED")
            tap(R.id.widget_primary,"RUNNING")
            tap(R.id.widget_secondary,"IDLE")
            assertEquals(originalTask,Store(c).use { it.book(dayOf(System.currentTimeMillis())).current })
        } finally {
            host.stopListening()
            host.deleteAppWidgetId(id)
            host.deleteHost()
            ins.uiAutomation.dropShellPermissionIdentity()
            TimerEngine.rest(c)
            settings.saveBasic(old.ai.provider,old.ai.key,old.webhook,old.enabled,old.target)
        }
    }
}
