package com.focusinbox.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class DayPlanningTest {
    private val date=LocalDate.parse("2026-12-31")
    private fun time(n:Int)=date.zero()+n*60_000L
    private val planned=listOf(Slot("go",600,660,"实验"),Slot("go",660,690,"读书"),
        Slot("go",705,735,"组会",fixed=true),Slot("go",740,800,"整理数据"))
    private val log=TaskLog("go",time(600),running=null,end=time(700),label="实验",seconds=6000)
    private val day=TaskDay(emptyMap(),logs=listOf(log),slots=planned)
    @Test fun fixedMeetingsSurviveAndLateChangesAreAllOrNothing() {
        val preview=day.shiftAfterOverrun(date,time(700))!!
        assertEquals(40,preview.delay)
        assertEquals(listOf(600,705,735,780),preview.slots.map { it.from })
        assertEquals(planned[2],preview.slots[1])
        assertTrue(preview.slots.isValidPlan())
        assertEquals(660,planned[1].from)
        assertNull(day.copy(slots=preview.slots).shiftAfterOverrun(date,time(700)))
        assertNull(day.copy(slots=planned+Slot("go",1410,1430)).shiftAfterOverrun(date,time(700)))
        assertEquals(planned,TimeBookJson.readPlan(TimeBookJson.plan(planned)))
    }
    @Test fun oneLateDayIsNotARecurringProblem() {
        assertNull(estimateOverruns(listOf(day),time(800)))
        assertEquals(Estimate("实验",2,4800L),estimateOverruns(listOf(day,day),time(800)))
        assertNull(estimateOverruns(listOf(day,day.copy(logs=listOf(log.copy(project="thesis")))),time(800)))
    }
    @Test fun separateProjectsAndTasksHaveSeparateNotes() {
        assertEquals(workKey("go","实验"),workKey("go"," 实验 "))
        assertNotEquals(workKey("go","实验"),workKey("go","第三章"))
        assertNotEquals(workKey("go","实验"),workKey("thesis","实验"))
    }
}
