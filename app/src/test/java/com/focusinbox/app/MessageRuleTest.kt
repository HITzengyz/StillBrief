package com.focusinbox.app

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class MessageRuleTest {
    private val m=NoticeMatch("wx","微信","课题组","提前，改时间、面试,EARLY")
    private val n=Notice(1,"key","wx","微信","课题组","导师：明天提前半个小时",1000,"group")
    @Test fun titleAndAppMustAgreeAndAnyLiteralWordWorks() {
        assertTrue(m.matches(n))
        assertTrue(m.matches(n.copy(body="Early tomorrow")))
        assertFalse(m.matches(n.copy(pkg="wechat")))
        assertFalse(m.matches(n.copy(title="课题组 2")))
        assertFalse(m.matches(n.copy(body="午饭")))
        assertFalse(m.copy(title="",keywords="  ,、").valid)
        assertTrue(m.copy(keywords="").matches(n))
        assertTrue(m.copy(title="").matches(n))
    }
    @Test fun mandatoryKeepDoesNotDependOnTheModelAndMuteStaysOutOfThePayload() {
        val forced=applyFeedback(listOf(n),listOf(MessageRule(m,Feedback.KEEP)))
        assertTrue(forced.single().hardKeep)
        val result=Policy.parse("""{"selected_ids":[],"message":""}""",forced)
        assertEquals(setOf(1L),result.ids)
        assertTrue(result.message.contains(n.body))
        val muted=applyFeedback(listOf(n.copy(kind="private")),listOf(MessageRule(m,Feedback.MUTE)))
        assertTrue(muted.isEmpty())
        assertFalse(n.forceKeep)
    }
    @Test fun todayUsesTheReceiveTimeEvenWhenRetryingAfterMidnightOrClockChange() {
        val zone=ZoneId.of("America/New_York")
        val day=LocalDate.of(2025,3,9).atStartOfDay(zone).toInstant().toEpochMilli()
        val mute=MessageRule.today(m,day+1000,zone)
        assertEquals(day+23*3600_000L,mute.expiresAt)
        val result=applyFeedback(listOf(n.copy(at=day-1),n.copy(at=mute.expiresAt-1),n.copy(at=mute.expiresAt)),listOf(mute))
        assertEquals(listOf(day-1,mute.expiresAt),result.map { it.at })
    }
}
