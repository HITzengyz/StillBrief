package com.focusinbox.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class TimeBookTest {
    private val k=LocalDate.parse("2026-12-29")
    private val start=k.atStartOfDay(plannerZone).toInstant().toEpochMilli()+3600000
    private val empty=TimeBook().day(k)
    private fun finish(id:String,at:Long,minutes:Int)=TaskLog(id,at).change(TaskAction.STOP,at+minutes*60000)
    @Test fun pauseExcludesBreakAndMidnightUsesStartDate() {
        val at=start+23*3600000-10000
        val log=TaskLog("paint",at).change(TaskAction.PAUSE,at+5000).change(TaskAction.RESUME,at+15000)
        assertEquals(20,log.elapsed(at+30000))
        assertEquals(k,dayOf(log.start))
        assertEquals(k.plusDays(1),dayOf(at+30000))
        assertEquals(LocalDate.parse("2026-12-28"),k.monday())
    }
    @Test fun workRewardRequiresDoneAndDeductsLaterTime() {
        val first=finish("thesis",start,60)
        val ps=Project.defaults
        assertEquals(0,empty.copy(logs=listOf(first)).reward(ps,start))
        val done=empty.copy(logs=listOf(first.copy(done=true)))
        assertEquals(1800,done.reward(ps,start))
        assertEquals(1200,done.copy(logs=done.logs+finish("thesis",start+3600000,10)).reward(ps,start))
        assertEquals("2:30:00",done.time(ps.last(),ps,start))
    }
    @Test fun countingUpAndOvertimeNeverGoNegative() {
        val ps=Project.defaults
        val day=empty.copy(logs=listOf(finish("thesis",start,95),finish("paint",start+7200000,23)))
        assertEquals("+05:00",day.time(ps[0],ps,start))
        assertEquals("23:00",day.time(ps[3],ps,start))
    }
    @Test fun daysDeduplicateAndMinutesAccumulate() {
        val d=empty.copy(logs=listOf(finish("gym",start,30),finish("gym",start+3600000,10),finish("paint",start+7200000,35)))
        val b=TimeBook(days=mapOf(k to d,k.minusDays(2) to d,k.plusDays(1) to d))
        assertEquals(2,b.weekly(k,b.projects[2],start))
        assertEquals(70,b.weekly(k,b.projects[3],start))
    }
    @Test fun shixuRoundTripKeepsPriorDayAndRejectsConcurrentImports() {
        val d=empty.copy(focus="论文",review="=A1",logs=listOf(finish("thesis",start,40)))
        val b=TimeBook(days=mapOf(k to d),goalsRev="g1")
        val parsed=TimeBookJson.decode(JSONObject(TimeBookJson.encode(b)))
        assertEquals(b,parsed)
        assertEquals(d,b.merge(parsed.copy(days=mapOf(k to empty))).days[k])
        assertTrue(TimeBookJson.csv(b,start).contains("'=A1"))
        val running=d.copy(logs=listOf(TaskLog("paint",start)))
        assertThrows(IllegalArgumentException::class.java) { b.merge(b.copy(days=mapOf(k to running))) }
        val duplicate=running.copy(logs=running.logs+TaskLog("gym",start))
        assertThrows(IllegalArgumentException::class.java) {
            TimeBookJson.decode(JSONObject(TimeBookJson.encode(b.copy(days=mapOf(k to duplicate)))))
        }
    }
}
