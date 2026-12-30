package com.focusinbox.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class AgendaTest {
    private val k=LocalDate.of(2026,12,30)
    private val plan=Slot("thesis",540,720,"修改第 4 章")
    private val d=TimeBook().day(k).copy(slots=listOf(plan))
    @Test fun snapsMovesAndResizes() {
        assertEquals(540 to 720,pullRange(Pull.CREATE,null,538,715))
        assertEquals(540 to 720,pullRange(Pull.CREATE,null,724,538))
        assertEquals(570 to 750,pullRange(Pull.MOVE,plan,609,640))
        assertEquals(1260 to 1440,pullRange(Pull.MOVE,plan,550,1439))
        assertEquals(525 to 720,pullRange(Pull.TOP,plan,540,527))
        assertEquals(540 to 795,pullRange(Pull.BOTTOM,plan,716,792))
        assertEquals(1425 to 1440,pullRange(Pull.CREATE,null,1438,1439))
    }
    @Test fun rejectsCollisionsButAllowsAdjacentPlans() {
        assertTrue(listOf(plan,Slot("go",720,750)).isValidPlan())
        assertFalse(listOf(plan,Slot("go",719,750)).isValidPlan())
        assertFalse(listOf(plan.copy(from=725)).isValidPlan())
        assertFalse(listOf(plan.copy(until=1441)).isValidPlan())
    }
    @Test fun baselineOnlyFreezesOnceAndRoundTrips() {
        val revised=plan.copy(from=554)
        val before=d.withPlan(listOf(revised),510)
        assertNull(before.baseline)
        val after=before.withPlan(emptyList(),600).withPlan(d.slots,660)
        assertEquals(listOf(revised),after.baseline)
        val b=TimeBook(days=mapOf(k to after),goalsRev="a")
        assertEquals(b,TimeBookJson.decode(JSONObject(TimeBookJson.encode(b))))
        val legacy=TimeBookJson.day(k,TimeBook().day(k))
        assertTrue(TimeBookJson.parseDay(k,legacy).slots.isEmpty())
    }
    @Test fun pauseLeavesARealGap() {
        val a=k.zero()+540*60000
        val log=TaskLog("thesis",a).change(TaskAction.PAUSE,a+60000)
            .change(TaskAction.RESUME,a+120000).change(TaskAction.STOP,a+300000)
        assertEquals(240,log.seconds)
        val book=TimeBook(days=mapOf(k to d.copy(logs=listOf(log))))
        val saved=TimeBookJson.decode(JSONObject(TimeBookJson.encode(book))).day(k).logs.single()
        assertEquals(listOf(Stretch(a,a+60000),Stretch(a+120000,a+300000)),saved.stretches(a+900000))
    }
}
