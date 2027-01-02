package com.focusinbox.app

import android.app.AlertDialog
import android.content.Intent
import android.view.View
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class MessagePlanTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext
    @Test fun scheduledAndUnscheduledAreExclusiveAndNeverReplaceAnExistingSlot() {
        c.deleteDatabase("ideas.db")
        val k=dayOf().plusDays(1)
        val idea=PlanSuggestion("msg-sample","组会",k.toString(),"15:00")
        Store(c,"ideas.db").use { db ->
            assertTrue(db.keepIdea(idea))
            assertTrue(db.keepIdea(idea))
            assertEquals(listOf(idea),db.pendingIdeas())
            val event=Slot("thesis",900,930,idea.title,idea.id)
            val original=Slot("thesis",890,910,"阅读")
            assertTrue(db.replacePlan(k,emptyList(),listOf(original)))
            assertFalse(db.scheduleIdea(k,event))
            assertEquals(listOf(original),db.book(k).day(k).slots)
            assertEquals(listOf(idea),db.pendingIdeas())
            assertTrue(db.scheduleIdea(k,event.copy(from=910)))
            assertFalse(db.scheduleIdea(k.plusDays(1),event))
            assertFalse(db.keepIdea(idea))
            assertEquals(k,db.scheduled(idea.id))
            assertTrue(db.pendingIdeas().isEmpty())
            val task=idea.copy(id="msg-c",title="准备实验结果")
            assertTrue(db.keepIdea(task))
            assertTrue(db.acceptPlan(k.plusDays(1),emptyList(),RemotePlan("1",listOf(event.copy(id=task.id)),emptyMap())))
            assertTrue(db.pendingIdeas().isEmpty())
        }
    }

    @Test fun summaryReviewCancelAndConfirm() {
        assumeTrue(c.packageName.endsWith(".plannerqa"))
        val k=dayOf().plusDays(2)
        TimerEngine.rest(c)
        Store(c).use { db ->
            assertTrue(db.clear())
            val at=System.currentTimeMillis()-30_000
            db.startFocus(15,FocusMode.SINGLE,at)
            db.insert(Notice(key="meeting",pkg="demo",app="Chat",title="Lab",body="15:00 组会",at=at+1,kind="private"))
            db.stopFocus(at+2)
            val id=db.batches().single().id
            val n=db.notices(id).single()
            val idea=PlanSuggestion("msg-"+newId(),"组会",k.toString(),"15:00")
            assertTrue(db.saveAnalysis(id,"QUEUED",Selection(setOf(n.id),"请确认组会",listOf(idea))))
            assertTrue(db.transition(id,"READY","DONE"))
            val before=db.book(k).day(k).slots
            val a=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            try {
                ins.runOnMainSync {
                    a.openSummaries()
                    a.content.findViewById<View>(R.id.idea_convert).performClick()
                }
                ins.waitForIdleSync()
                ins.runOnMainSync {
                    val dialog=a.activeTestDialog()
                    assertEquals(k.toString(),dialog.findViewById<EditText>(R.id.idea_date).text.toString())
                    assertEquals("15:00",dialog.findViewById<EditText>(R.id.idea_from).text.toString())
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
                }
                ins.waitForIdleSync()
                assertEquals(before,db.book(k).day(k).slots)
                ins.runOnMainSync {a.content.findViewById<View>(R.id.idea_convert).performClick()}
                ins.waitForIdleSync()
                ins.runOnMainSync {
                    val dialog=a.activeTestDialog()
                    dialog.findViewById<EditText>(R.id.idea_title).setText("实验组会")
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                }
                ins.waitForIdleSync()
                val event=db.book(k).day(k).slots.single { it.id==idea.id }
                assertEquals("实验组会",event.title)
                assertEquals(900,event.from)
                assertEquals(930,event.until)
                assertEquals(k,a.planner.date)
                assertTrue(db.clear())
                assertTrue(db.suggestions(id).isEmpty())
                assertEquals(k,db.scheduled(idea.id))
            } finally {
                ins.runOnMainSync { a.finish() }
                db.replacePlan(k,db.book(k).day(k).slots,before)
            }
        }
    }
}
