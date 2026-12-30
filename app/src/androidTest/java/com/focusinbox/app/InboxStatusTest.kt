package com.focusinbox.app

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class InboxStatusTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext

    // Only the disposable test installation may have its settings and inbox replaced.
    private fun withFailures(count:Int,run:(MainActivity,Store)->Unit) {
        assumeTrue(c.packageName.endsWith(".plannerqa"))
        val settings=Settings(c)
        settings.saveBasic("test-key","https://example.invalid/test",true)
        val now=System.currentTimeMillis()
        Store(c).use { db ->
            db.stopFocus()
            assertTrue(db.clear())
            db.startFocus(35,FocusMode.SINGLE,now-60_000)
            repeat(count) { i ->
                val at=now-55_000+i*100
                assertTrue(db.insert(Notice(key="test-$i",pkg="example",app="Chat",title="Meeting",body="Room $i",at=at)))
                val id=db.createBatch(at+1)!!
                assertTrue(db.transition(id,"QUEUED","FAILED",error=ErrorCode.NETWORK.encoded()))
            }
            db.stopFocus(now-1)
            val activity=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            try { run(activity,db) } finally {
                ins.runOnMainSync { activity.finish() }
                settings.enabled=false
                db.clear()
            }
        }
    }

    private fun tapRefresh(a:MainActivity) {
        val xy=IntArray(2)
        ins.runOnMainSync {
            val found=ArrayList<View>()
            a.findViewById<View>(R.id.page_header).findViewsWithText(found,a.tr(R.string.refresh),
                View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
            val button=found.single()
            assertTrue(button.isShown && button.isEnabled)
            button.getLocationOnScreen(xy)
            xy[0]+=button.width/2
            xy[1]+=button.height/2
        }
        val start=SystemClock.uptimeMillis()
        for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
            val event=MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,xy[0].toFloat(),xy[1].toFloat(),0)
            ins.sendPointerSync(event)
            event.recycle()
        }
        ins.waitForIdleSync()
    }

    @Test fun refreshReturnsToNewestOnBothTabsWithoutReplayingFailures()=withFailures(12) { a,db ->
        a.changeSection { a.openSummaries() }
        val ids=db.pendingReview().map { it.id }
        for(raw in listOf(false,true)) {
            if(raw) a.changeSection {
                val tabs=ArrayList<View>()
                a.content.findViewsWithText(tabs,a.tr(R.string.design_notifications),View.FIND_VIEWS_WITH_TEXT)
                tabs.filterIsInstance<TextView>().single { it.text.toString()==a.tr(R.string.design_notifications) }.performClick()
            }
            ins.runOnMainSync {
                val scroller=a.content.parent as ScrollView
                scroller.scrollTo(0,500)
                assertTrue(scroller.scrollY>0)
            }
            tapRefresh(a)
            ins.runOnMainSync {
                assertEquals(0,(a.content.parent as ScrollView).scrollY)
                assertNotNull(a.content.findViewById<View>(if(raw) R.id.notice_actions else R.id.review_batch))
            }
            assertEquals(ids,db.pendingReview().map { it.id })
            assertTrue(db.pendingReview().all { it.state=="FAILED" })
        }
    }

    @Test fun testResultAndOldFailuresAreIndependentAfterReturning()=withWidgetListener {
        withFailures(2) { a,db -> verifyStatus(a,db) }
    }

    private fun verifyStatus(a:MainActivity,db:Store) {
        val settings=a.settings
        val ai=settings.provider.id
        val target=settings.destination.name
        val failed=TestStamp(error=ErrorCode.NETWORK.encoded())
        fun overview()=a.content.findViewById<TextView>(R.id.check_overview).text.toString()
        settings.recordTest(ai,failed)
        a.changeSection { a.show(2) }
        ins.runOnMainSync { assertEquals(a.tr(R.string.prefs_test_stage_ai),overview()) }
        a.openSection(R.id.settings_diagnostics)
        settings.recordTest(ai,TestStamp())
        settings.recordTest(target,TestStamp())
        a.changeSection { a.show(CHECK_PAGE) }
        ins.runOnMainSync { assertNotNull(a.content.findViewById<View>(R.id.pending_history)) }
        a.backFromSection()
        ins.runOnMainSync {
            assertEquals(a.tr(R.string.prefs_healthy),overview())
            val count=ArrayList<View>()
            a.content.findViewById<View>(R.id.pending_history).findViewsWithText(
                count,a.tr(R.string.focus_attention,2),View.FIND_VIEWS_WITH_TEXT)
            assertEquals(1,count.size)
        }
        assertEquals(2,db.pendingReview().size)
        if(InstrumentationRegistry.getArguments().getString("inboxCapture")=="true") {
            ins.waitForIdleSync()
            val shot=ins.uiAutomation.takeScreenshot()!!
            java.io.File(c.cacheDir,"status.png").outputStream().use {
                shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)
            }
            shot.recycle()
        }
        a.openSection(R.id.pending_history)
        repeat(2) { a.changeSection { a.content.findViewById<View>(R.id.review_batch).performClick() } }
        assertTrue(db.pendingReview().isEmpty())
        assertEquals(2,db.batches().count { it.state=="FAILED" })
        a.changeSection { a.show(2) }
        ins.runOnMainSync {
            assertNull(a.content.findViewById<View>(R.id.pending_history))
            assertEquals(a.tr(R.string.prefs_healthy),overview())
        }
        settings.recordTest(target,failed)
        a.changeSection { a.show(2) }
        ins.runOnMainSync { assertEquals(a.tr(R.string.prefs_test_stage_delivery),overview()) }
    }
}
