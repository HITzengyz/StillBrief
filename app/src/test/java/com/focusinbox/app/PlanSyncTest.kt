package com.focusinbox.app

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class PlanSyncTest {
    private val k=LocalDate.of(2026,12,30)
    private val s=Slot("go",540,600,"面试准备")
    private val b=RemotePlan("a".repeat(32),listOf(s),mapOf("go" to "学习"))
    private val other=RemotePlan("b".repeat(32),listOf(s.copy(title="读论文")),b.names)
    private val deleted=RemotePlan("c".repeat(32),emptyList(),emptyMap())
    @Test fun mergingAndOfflineDeletion() {
        assertEquals(PlanChange.PUSH,comparePlans(b.slots,null,null))
        assertEquals(PlanChange.PULL,comparePlans(emptyList(),null,b))
        assertEquals(PlanChange.PULL,comparePlans(b.slots,b,deleted))
        assertEquals(PlanChange.PUSH,comparePlans(emptyList(),b,b))
        assertEquals(PlanChange.SAME,comparePlans(other.slots,b,other))
        assertEquals(PlanChange.CONFLICT,comparePlans(emptyList(),b,other))
        assertEquals(PlanChange.CONFLICT,comparePlans(other.slots,b,deleted))
        assertEquals(PlanChange.CONFLICT,comparePlans(b.slots,null,deleted))
        assertEquals(PlanChange.CONFLICT,comparePlans(b.slots,null,other))
    }
    @Test fun exportOnlyIncludesScheduledTimes() {
        val d=TaskDay(emptyMap(),review="private",slots=listOf(s,s.copy(id=newId(),from=1380,until=1440,title="")))
        val b=TimeBook(days=mapOf(k to d,k.plusDays(1) to d))
        val raw=ICalendar.render(b.planEvents(k),0)
        assertTrue(raw.contains("DTSTART:20261230T010000Z\r\nDTEND:20261230T020000Z"))
        assertTrue(raw.contains("DTEND:20261230T160000Z\r\nSUMMARY:学习"))
        assertFalse(raw.contains("private"))
        assertEquals(2,Regex("BEGIN:VEVENT").findAll(raw).count())
    }
    @Test fun escapeAndFoldUtf8ByOctets() {
        val title="🧭计划".repeat(18)
        val text=ICalendar.render(listOf(PlanEvent("day/1",title+",;\n二\\",0,60000)),0)
        assertTrue(text.split("\r\n").all { it.toByteArray().size<=75 })
        assertTrue(text.replace("\r\n ","").contains("SUMMARY:"+title+"\\,\\;\\n二\\\\"))
    }
}
