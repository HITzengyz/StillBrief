package com.focusinbox.app

import android.view.View
import android.widget.FrameLayout
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import java.time.LocalDate
import org.json.JSONObject

@RunWith(AndroidJUnit4::class)
class PlannerStoreTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val context get()=ins.targetContext
    private val file="test-shixu.db"
    private val k=LocalDate.of(2026,12,29)
    private val at=k.atStartOfDay(plannerZone).toInstant().toEpochMilli()+3600000
    private lateinit var db: Store
    @Before fun open() { context.deleteDatabase(file); db=Store(context,file) }
    @After fun close() { db.close(); context.deleteDatabase(file) }
    private fun task(a: TaskAction,p: String,second: Int,id: String?=db.book(k).current?.id) =
        assertTrue(db.taskCommand(a,p,id,35,at+1000L*second))
    @Test fun independentTasksDontSplitOrStopRunningLoop() {
        val initial=db.startFocus(35,FocusMode.LOOP,at)
        assertFalse(db.followTasks())
        task(TaskAction.START,"thesis",2)
        task(TaskAction.PAUSE,"thesis",7)
        task(TaskAction.RESUME,"thesis",17)
        task(TaskAction.START,"go",30)
        task(TaskAction.STOP,"go",40)
        assertEquals(initial,db.timer())
        val d=db.book(k).day(k)
        assertEquals(18L,d.spent("thesis",at+42000))
        assertEquals(10L,d.spent("go",at+42000))
        assertEquals(0L,d.reward(Project.defaults,at+42000))
    }
    @Test fun linkedTaskOwnsEveryCycleAndOnlySummarizesPendingOnce() {
        db.followTasks(true)
        task(TaskAction.START,"thesis",0)
        assertTrue(db.taskOwned())
        assertEquals(FocusMode.LOOP,db.timer().mode)
        assertTrue(db.advanceTimer(now=at+35*60000))
        assertEquals(1L,db.timer().completedRounds)
        val id=db.book(k).current!!.id
        db.close(); db=Store(context,file)
        task(TaskAction.PAUSE,"thesis",2101)
        assertEquals("PAUSED",db.timer().state)
        task(TaskAction.RESUME,"thesis",2141)
        assertEquals("RUNNING",db.timer().state)
        assertTrue(db.insert(Notice(key="one",pkg="chat",app="chat",title="项目",body="确认会议",at=at+2142000L)))
        task(TaskAction.DONE,"thesis",2145)
        assertEquals("IDLE",db.timer().state)
        assertFalse(db.taskOwned())
        assertEquals(1,db.claimableBatches().size)
        assertFalse(db.taskCommand(TaskAction.DONE,"thesis",id,35,at+2146000))
        val d=db.book(k).day(k)
        assertEquals(2105L,d.logs.single().seconds)
        assertEquals(3295L,d.reward(Project.defaults,at+2200000))
    }
    @Test fun manualTimerIsNeverTakenOverByTask() {
        db.followTasks(true)
        val t=db.startFocus(25,FocusMode.SINGLE,at)
        task(TaskAction.START,"paint",1)
        task(TaskAction.PAUSE,"paint",11)
        task(TaskAction.STOP,"paint",50)
        assertEquals(t,db.timer())
    }
    @Test fun oldWidgetAndOldSessionCannotStopNextTask() {
        db.followTasks(true)
        task(TaskAction.START,"thesis",1)
        val first=db.book(k).current!!.id
        task(TaskAction.START,"paint",60)
        assertFalse(db.taskCommand(TaskAction.STOP,"thesis",first,35,at+63000))
        db.followTasks(false)
        task(TaskAction.STOP,"paint",90)
        assertEquals("RUNNING",db.timer().state)
        assertFalse(db.taskOwned())
    }
    @Test fun linkedFocusControlsMirrorTaskIncludingPausedSpan() {
        db.followTasks(true)
        task(TaskAction.START,"go",5)
        db.pauseFocus(at+10000)
        assertNull(db.book(k).current!!.running)
        db.startFocus(30,FocusMode.SINGLE,at+20000)
        db.stopFocus(at+35000)
        assertNull(db.book(k).current)
        assertEquals(20L,db.book(k).day(k).logs.single().seconds)
    }
    @Test fun fileImportDoesNotReplaceGoalsAndExistingDays() {
        val src=TimeBook(days=mapOf(k to TimeBook().day(k).copy(focus="test")),goalsRev="g")
        val parsed=TimeBookJson.decode(JSONObject(TimeBookJson.encode(src)))
        assertEquals(1,db.importPlanner(parsed))
        db.editDay(k) { it.copy(focus="local") }
        assertEquals(0,db.importPlanner(parsed))
        assertEquals("local",db.book(k).day(k).focus)
        assertTrue(db.clear())
        assertEquals("local",db.book(k).day(k).focus)
    }
    @Test fun activeRemoteViewsShowControlsAndIdleViewsSwitchBack() {
        task(TaskAction.START,"go",1)
        val running=db.book(k)
        task(TaskAction.STOP,"go",3)
        val idle=db.book(k)
        ins.runOnMainSync {
            val parent=FrameLayout(context)
            val view=PlannerWidget.render(context,running,at+2000).apply(context,parent)
            assertEquals(View.VISIBLE,view.findViewById<View>(R.id.task_box).visibility)
            PlannerWidget.render(context,idle,at+4000).reapply(context,view)
            assertEquals(View.GONE,view.findViewById<View>(R.id.task_box).visibility)
            assertEquals(View.VISIBLE,view.findViewById<View>(R.id.task_slot2).visibility)
        }
    }

    @Test fun individualPeriodCanOptOutWithoutChangingManualDefaults() {
        db.followTasks(true)
        assertTrue(db.saveProject(Project.defaults[2],k,0))
        assertTrue(db.saveProject(Project.defaults[1],k,45))
        task(TaskAction.START,"gym",1)
        assertEquals("IDLE",db.timer().state)
        task(TaskAction.START,"go",2)
        assertEquals(45*60000L,db.timer().interval)
        task(TaskAction.START,"gym",80)
        assertEquals("IDLE",db.timer().state)
        assertEquals(78L,db.book(k).day(k).spent("go",at+90000L))
    }
}
