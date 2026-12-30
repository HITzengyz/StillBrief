package com.focusinbox.app

import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class AgendaStoreTest {
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val c=ins.targetContext
    private val file="test-plan-blocks.db"
    private val k=LocalDate.of(2026,12,30)
    private val slot=Slot("thesis",540,630,"第 4 章")
    private val next=Slot("go",630,690)
    private val start=k.zero()+540*60000
    private val end=k.zero()+630*60000
    private lateinit var db:Store
    @Before fun setup() {
        c.deleteDatabase(file)
        db=Store(c,file)
        assertTrue(db.replacePlan(k,emptyList(),listOf(slot,next),start-1000))
    }
    @After fun tearDown() { db.close(); c.deleteDatabase(file) }

    @Test fun defaultIsReminderOnlyAndWidgetFollowsClock() {
        assertFalse(db.autoAgenda())
        assertEquals(start,db.applyAgenda(start-5000,35))
        assertEquals(end,db.applyAgenda(start,35))
        assertNull(db.book(k).current)
        val b=db.book(k)
        val agenda=db.agenda(start,b)
        ins.runOnMainSync {
            val v=AgendaWidget.render(c,b,agenda,start).apply(c,FrameLayout(c))
            assertEquals("第 4 章",v.findViewById<TextView>(R.id.agenda_title).text.toString())
            assertEquals(c.getString(R.string.task_start),v.findViewById<TextView>(R.id.agenda_start).text.toString())
            assertEquals(View.GONE,v.findViewById<View>(R.id.agenda_finish).visibility)
        }
        assertTrue(db.taskCommand(TaskAction.START,slot.project,null,35,start+60000))
        db.applyAgenda(end,35)
        assertEquals("thesis",db.book(k).current?.project)
        assertEquals(next,db.agenda(end).current?.slot)
    }
    @Test fun delayedWakeAndAdjacentBlocksRespectActualTimesAndFocus() {
        val focus=db.startFocus(35,FocusMode.LOOP,start-5000)
        db.autoAgenda(true,start-5000)
        db.applyAgenda(start+60000,35)
        assertEquals(start+60000,db.book(k).current?.start)
        db.close();db=Store(c,file)
        db.applyAgenda(end+20000,35)
        val day=db.book(k).day(k)
        assertEquals(2,day.logs.size)
        assertEquals(89*60L,day.logs.first().seconds)
        assertEquals(end,day.logs.first().end)
        assertEquals("第 4 章",day.logs.first().label)
        assertFalse(day.logs.first().done)
        assertEquals(end+20000,day.logs.last().start)
        assertEquals(focus,db.timer())
        db.applyAgenda(end+3900000,35)
        assertFalse(db.hasTask())
    }
    @Test fun neverTakesOverPausedTaskOrReplaysConsumedSlot() {
        db.autoAgenda(true,start-10000)
        db.taskCommand(TaskAction.START,"paint",null,35,start-8000)
        val id=db.book(k).current!!.id
        db.taskCommand(TaskAction.PAUSE,"paint",id,35,start-1000)
        db.applyAgenda(start,35)
        assertEquals(id,db.book(k).current?.id)
        db.taskCommand(TaskAction.STOP,"paint",id,35,start+1000)
        db.applyAgenda(start+5000,35)
        assertFalse(db.hasTask())
        db.applyAgenda(end,35)
        val active=db.book(k).current!!
        db.taskCommand(TaskAction.STOP,"go",active.id,35,end+9000)
        db.applyAgenda(end+15000,35)
        assertFalse(db.hasTask())
    }
    @Test fun linkedTimerWrapsUpAndNoLateBackfill() {
        db.autoAgenda(true,start-1000)
        db.followTasks(true)
        db.applyAgenda(end+6000,25)
        assertTrue(db.taskOwned())
        assertEquals(25*60000L,db.timer().interval)
        db.applyAgenda(end+3600000L,25)
        assertEquals("IDLE",db.timer().state)
        assertFalse(db.hasTask())
        assertEquals("go",db.book(k).day(k).logs.single().project)
    }
    @Test fun togglingDuringASlotDoesNotInventRecords() {
        db.autoAgenda(true,start+5000)
        db.applyAgenda(start+9000,35)
        assertFalse(db.hasTask())
        db.applyAgenda(end,35)
        db.autoAgenda(false,end+2000)
        db.applyAgenda(end+3650000,35)
        assertEquals("go",db.book(k).current?.project)
    }
    @Test fun editsProtectOriginalAndDoNotOverwriteActual() {
        db.taskCommand(TaskAction.START,"paint",null,35,start)
        val actual=db.book(k).current
        val before=listOf(slot,next)
        assertFalse(db.replacePlan(k,before,before+Slot("gym",560,600),start))
        assertTrue(db.replacePlan(k,before,listOf(next),start))
        assertFalse(db.replacePlan(k,before,emptyList(),start))
        assertEquals(actual,db.book(k).current)
        assertEquals(before,db.book(k).day(k).baseline)
    }
    @Test fun noLostStartsOverWeekOrMidnight() {
        val later=k.plusDays(18)
        db.replacePlan(later,emptyList(),listOf(Slot("go",0,120)),start)
        db.autoAgenda(true,start)
        assertEquals(later.zero(),db.applyAgenda(k.plusDays(1).zero(),35))
        db.applyAgenda(later.zero(),35)
        assertEquals("go",db.book(later).current?.project)
    }
}
