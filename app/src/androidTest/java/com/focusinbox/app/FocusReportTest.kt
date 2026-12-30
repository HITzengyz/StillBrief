package com.focusinbox.app

import android.content.Intent
import android.view.View
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class FocusReportTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext
    private fun withStore(action: (Store)->Unit) {
        val name="focus-report-test.db"
        c.deleteDatabase(name)
        try { Store(c,name,emptySet()).use(action) } finally { c.deleteDatabase(name) }
    }
    private fun add(db: Store,at: Long,state: String): Long {
        assertTrue(db.insert(Notice(key="chat-$at",pkg="chat",app="Chat",title="Alex",body="Today?",at=at)))
        val id=db.createBatch(at+1)!!
        assertTrue(db.transition(id,"QUEUED",state))
        return id
    }
    @Test fun oldFailuresSurviveEmptyRoundsAndTheHistoryLimitUntilReviewedOrRetried()=withStore { db ->
        val first=db.startFocus(1,FocusMode.LOOP,100)
        val id=add(db,200,"FAILED")
        db.advanceTimer(first.token,first.end+60_000)
        val report=db.focusReport()
        assertEquals(first.end+60_000,report.latest!!.at)
        assertEquals(0,report.latest!!.count)
        assertEquals(id,report.issue!!.id)
        assertEquals("FAILED",report.status)
        repeat(81) { add(db,121_000L+it*10,"EMPTY") }
        assertTrue(db.batches().none { it.id==id })
        val retry=add(db,123_000,"WAITING_RETRY")
        assertEquals(2,db.focusReport().count)
        assertEquals("FAILED",db.focusReport().status)
        db.markReviewed(id)
        assertEquals("FAILED",db.get(id)!!.state)
        assertEquals("WAITING_RETRY",db.focusReport().status)
        db.markReviewed(retry)
        assertEquals(retry,db.pendingReview().single().id)
        assertTrue(db.retry(id))
        assertTrue(db.focusReport().busy)
        assertTrue(db.transition(id,"QUEUED","UNCERTAIN"))
        assertEquals("UNCERTAIN",db.focusReport().status)
        assertTrue(db.transition(retry,"WAITING_RETRY","DONE"))
        assertTrue(db.retry(id))
        assertTrue(db.transition(id,"READY","DONE"))
        assertEquals(0,db.focusReport().count)
        assertEquals("DONE",db.focusReport().status)
    }
    @Test fun acknowledgementOnlyUnpinsAndDoesNotDiscardAnOlderFailedBatch()=withStore { db ->
        db.startFocus(20,FocusMode.SINGLE,1000)
        val failed=add(db,1100,"FAILED")
        val completed=add(db,1200,"DONE")
        db.markReviewed(failed); db.prune()
        assertTrue(db.pendingReview().isEmpty())
        assertNull(db.get(completed))
        assertEquals("FAILED",db.get(failed)!!.state)
        assertEquals(1,db.notices(failed).size)
        assertTrue(db.retry(failed))
    }
    @Test fun gapsRequireAnObservedDisconnectAndAreAcknowledgedByTimestamp()=withStore { db ->
        db.listenerInterrupted(90)
        assertNull(db.focusReport().gapAt)
        val t=db.startFocus(1,FocusMode.SINGLE,100)
        db.listenerInterrupted(200)
        db.listenerInterrupted(300)
        db.advanceTimer(t.token,t.end)
        db.acknowledgeGap(200)
        assertEquals("GAP",db.focusReport().status)
        db.acknowledgeGap(300)
        assertEquals("NO_NEW",db.focusReport().status)
        db.listenerInterrupted(t.end+1000)
        assertNull(db.focusReport().gapAt)
    }
    @Test fun homeAndWidgetKeepTheSameFailureAfterTheNextRoundIsEmpty() {
        val start=System.currentTimeMillis()-122_000L
        Store(c).use { db ->
            db.stopFocus()
            assertTrue(db.clear())
            val a=db.startFocus(1,FocusMode.LOOP,start)
            val id=add(db,start+100,"FAILED")
            db.advanceTimer(a.token,a.end)
            db.changeFocusMode(FocusMode.SINGLE,a.end+10)
            db.advanceTimer(db.timer().token,a.end+60_000)
            val activity=ins.startActivitySync(Intent(c,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            try {
                assertEquals("FAILED",FocusWidgets.snapshot(c).lastState)
                ins.runOnMainSync {
                    val action=activity.content.findViewById<TextView>(R.id.focus_issue)
                    assertTrue(action.text.contains(activity.getString(R.string.focus_failed)))
                    action.performClick()
                    activity.content.findViewById<View>(R.id.review_batch).performClick()
                }
                assertEquals("NO_NEW",FocusWidgets.snapshot(c).lastState)
                assertEquals("FAILED",db.get(id)!!.state)
            } finally { ins.runOnMainSync { activity.finish() }; db.clear() }
        }
    }
}
