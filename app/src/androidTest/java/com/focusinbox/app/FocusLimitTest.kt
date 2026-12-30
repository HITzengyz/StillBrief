package com.focusinbox.app

import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
import org.junit.*
import org.junit.Assert.*

class FocusLimitTest {
    private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val name="focus-limits-test.db"
    private lateinit var db: Store
    @Before fun before() { c.deleteDatabase(name); db=Store(c,name,emptySet()) { DeliveryTarget.LOCAL } }
    @After fun after() { db.close(); c.deleteDatabase(name) }
    private fun at(hour: Int,minute: Int=0,day: Int=1)=LocalDate.of(2026,4,day).atTime(hour,minute)
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun n(now: Long)=Notice(key="msg",pkg="chat",app="Test",title="张三",body="材料发一下",at=now,kind="private",sourceTime=now)
    private val plan=FocusPreset(0,"Writing",35,FocusMode.LOOP,DeliveryTarget.FEISHU,FocusLimit(until=12*60),9*60)

    @Test fun aDelayedAlarmDoesNotCountImaginaryRoundsPastTheCap() {
        val first=db.startFocus(35,FocusMode.LOOP,at(9),limit=FocusLimit(3))
        assertTrue(db.insert(n(at(9,1))))
        assertTrue(db.advanceTimer(first.token,at(15)))
        assertEquals("IDLE",db.timer().state)
        assertEquals(3L,db.timer().completedRounds)
        assertEquals(at(10,45),db.focusReport().latest?.at)
        assertEquals(1,db.batches().size)
        assertFalse(db.advanceTimer(first.token,at(15,1)))
        assertFalse(db.insert(n(at(15,2))))
    }
    @Test fun shortLastRoundIsAnalyzedOnceAndExcludesNoticesAtDeadline() {
        val first=db.startFocus(35,FocusMode.LOOP,at(9),limit=FocusLimit(until=12*60))
        assertTrue(db.advanceTimer(first.token,at(11,56)))
        assertEquals(5L,db.timer().completedRounds)
        assertEquals(at(12),db.timer().end)
        assertTrue(db.insert(n(at(11,58))))
        assertFalse(db.insert(n(at(12))))
        assertEquals(6L,db.timer().completedRounds)
        assertEquals("IDLE",db.timer().state)
        assertEquals(at(12),db.batches().single().roundEnd)
    }
    @Test fun deadlineAppliesDuringPauseAndSurvivesReopen() {
        db.startFocus(45,FocusMode.LOOP,at(23,40),limit=FocusLimit(until=5))
        val paused=db.pauseFocus(at(23,45))
        assertEquals(at(0,5,2),paused.alarmAt)
        db.close(); db=Store(c,name,emptySet())
        assertTrue(db.insert(n(at(23,50))))
        assertTrue(db.advanceTimer(paused.token,at(1,0,2)))
        assertEquals("IDLE",db.timer().state)
        assertEquals(1L,db.timer().completedRounds)
        assertEquals(at(0,5,2),db.batches().single().roundEnd)
    }
    @Test fun editingLimitsPreservesNoticesAndRestoresUnclippedClock() {
        val original=db.startFocus(45,FocusMode.SINGLE,at(9))
        assertTrue(db.insert(n(at(9,4))))
        val shorter=db.changeFocusMode(FocusMode.LOOP,at(9,5),FocusLimit(until=9*60+20))
        assertEquals(at(9,20),shorter.end)
        assertFalse(db.advanceTimer(original.token,at(9,6)))
        assertEquals(at(9,20),db.adjustRemaining(60,at(9,7))!!.end)
        db.pauseFocus(at(9,8))
        assertEquals(at(9,20),db.startFocus(35,FocusMode.LOOP,at(9,10)).end)
        val restored=db.changeFocusMode(FocusMode.LOOP,at(9,11),FocusLimit(2))
        assertEquals(at(10,9),restored.end)
        assertEquals(original.roundId,restored.roundId)
        assertEquals(1L,db.pendingCount())
        db.advanceTimer(restored.token,at(10,54))
        assertEquals(2L,db.timer().completedRounds)
        assertEquals(1,db.batches().size)
    }
    @Test fun dailyAlarmIsIdempotentAndNeverTakesOverAnActiveOrPausedSession() {
        val id=db.savePreset(plan,at(8))
        db.bindWidget(10,0,id)
        assertEquals(plan.copy(id=id),db.widgetBindings().getValue(10).getValue(0))
        assertEquals(at(9),db.nextSchedule())
        assertFalse(db.runSchedules(at(8,59)) { true })
        assertTrue(db.runSchedules(at(9,2)) { it==DeliveryTarget.FEISHU })
        assertEquals(at(9,2),db.timer().start)
        assertEquals(at(12),db.timer().stopAt)
        db.stopFocus(at(9,5))
        assertFalse(db.runSchedules(at(9,6)) { true })
        assertEquals(at(9,0,2),db.nextSchedule())
        db.startFocus(60,FocusMode.SINGLE,at(8,30,2))
        val paused=db.pauseFocus(at(8,45,2))
        assertFalse(db.runSchedules(at(9,0,2)) { true })
        assertEquals(paused,db.timer())
        db.stopFocus(at(10,0,2))
        assertFalse(db.runSchedules(at(13,0,3)) { true })
        assertFalse(db.runSchedules(at(9,0,4)) { false })
        db.removePreset(id)
        assertEquals(0L,db.nextSchedule())
    }
    @Test fun rebootAfterSeveralDaysResumesOnlyAnOpenDailyWindowOnce() {
        val original=db.savePreset(plan,at(8))
        assertFalse(db.runSchedules(at(8,30,3)) { true })
        assertTrue(db.runSchedules(at(10,10,5)) { true })
        assertEquals(at(10,10,5),db.timer().start)
        assertEquals(at(12,0,5),db.timer().stopAt)
        assertEquals(at(9,0,6),db.nextSchedule())
        db.stopFocus(at(10,30,5))
        assertFalse(db.runSchedules(at(11,0,5)) { true })
        db.removePreset(original)
        db.savePreset(plan.copy(startMinute=22*60,limit=FocusLimit(until=60)),at(16,0,6))
        assertTrue(db.runSchedules(at(0,20,10)) { true })
        assertEquals(at(1,0,10),db.timer().stopAt)
        db.advanceTimer(now=at(1,0,10))
        assertFalse(db.runSchedules(at(1,0,12)) { true })
        assertEquals("IDLE",db.timer().state)
    }

    @Test fun consecutiveWindowsAndClockChange() {
        db.savePreset(plan,at(7))
        db.savePreset(plan.copy(startMinute=14*60,limit=FocusLimit(until=18*60)),at(7))
        assertTrue(db.runSchedules(at(9)) { true })
        db.advanceTimer(now=at(12))
        assertEquals(at(14),db.nextSchedule())
        assertTrue(db.runSchedules(at(14)) { true })
        assertEquals(at(18),db.timer().stopAt)
        assertFalse(db.runSchedules(at(16,0,2),zoneChanged=true) { true })
        assertEquals(at(9,0,3),db.nextSchedule())
    }

    @Test fun lateStartSkipsOnlyAnOccupiedSlotNotAnAdjacentOne() {
        db.savePreset(plan,at(8))
        db.startFocus(20,FocusMode.SINGLE,at(8,50))
        db.advanceTimer(now=at(9,15))
        assertFalse(db.runSchedules(at(9,15)) { true })
        assertEquals(at(9,0,2),db.nextSchedule())
        db.startFocus(10,FocusMode.SINGLE,at(8,50,2))
        db.advanceTimer(now=at(9,5,2))
        assertTrue(db.runSchedules(at(9,5,2)) { true })
        assertEquals(at(12,0,2),db.timer().stopAt)
    }

    @Test fun expiredPauseCannotResumeIntoTomorrowOrReportAFalseGap() {
        val limit=FocusLimit(until=12*60)
        db.startFocus(35,FocusMode.LOOP,at(11,50),limit=limit)
        val paused=db.pauseFocus(at(11,55))
        db.listenerInterrupted(at(12))
        val settled=db.startFocus(35,FocusMode.LOOP,at(12)+1,limit=limit)
        assertEquals("IDLE",settled.state)
        assertNull(db.focusReport().gapAt)
        // The alarm can also win the race with a previously rendered Continue button.
        assertEquals(settled,db.startFocus(35,FocusMode.LOOP,at(12)+2,limit=limit,expectedToken=paused.token))
        assertEquals("RUNNING",db.startFocus(35,FocusMode.LOOP,at(12)+3,expectedToken=settled.token).state)
    }

    @Test fun listenerGapStopsAtLastRoundEvenIfAlarmRunsLate() {
        db.startFocus(35,FocusMode.LOOP,at(9),limit=FocusLimit(2))
        db.listenerInterrupted(at(10,10))
        assertNull(db.focusReport().gapAt)
        db.listenerInterrupted(at(10,9))
        assertEquals(at(10,9),db.focusReport().gapAt)
    }
}
