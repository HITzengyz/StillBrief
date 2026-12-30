package com.focusinbox.app

import java.time.Instant
import java.time.ZoneOffset
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UrgencyTest {
    private val now=Instant.parse("2026-10-10T15:05:00Z").toEpochMilli()
    private val end=now+30*60_000
    private val n=Notice(17,"lab","chat","Chat","张老师","现在方便来一下办公室吗？",now,"private")
    private fun candidate(text: String,priority: Boolean=false)=Urgency.candidate(n.copy(body=text),end,priority,ZoneOffset.UTC)

    @Test fun onlyActionsThatMayExpireBeforeNextCheckReachTheModel() {
        listOf(n.body,"请在 15:20 前把材料发我","下午3：20 前发来","reply by 3:15 PM",
            "15:20 前确认明天的安排","下午三点二十前把材料发我","下午3点半前发我","十五分钟内回电",
            "10分钟内把表给我","call me now","please reply within 5 minutes").forEach { assertTrue(it,candidate(it)) }
        listOf("15:35 前发给我","请在 17:45 前回复","下午四点前回复","半小时内回复","明天 15:20 前请尽快回复","安排在下周三，马上回复",
            "明早开会","马上抢优惠券","你的验证码 123456，立即登录","Please reply in 40 minutes",
            "明天去吃饭吗？","早安","晚上一起吃饭吧","收到").forEach { assertFalse(it,candidate(it)) }
        assertFalse(candidate("方便接个电话吗？"))
        assertTrue(candidate("方便接个电话吗？",true))
        assertFalse(candidate("下午茶时间到了",true))
        assertTrue(n.priority(setOf("张老师")))
        assertFalse(n.priority(setOf("张")))
    }

    @Test fun midnightWrapsAndOldHiddenOrNonCommunicationNotificationsStayQuiet() {
        val late=Instant.parse("2026-10-10T23:50:00Z").toEpochMilli()
        assertTrue(Urgency.candidate(n.copy(at=late,body="请在 00:05 前回复"),late+20*60_000,true,ZoneOffset.UTC))
        listOf(n.copy(at=end),n.copy(ongoing=true),n.copy(hidden=true),n.copy(summary=true),
            n.copy(kind="unknown"),n.copy(body="你收到一条新消息")).forEach {
            assertFalse(Urgency.candidate(it,end,true,ZoneOffset.UTC))
        }
    }

    @Test fun eachProviderReceivesOneNoticeOnlyAndMustReturnAnExactDecisionForItsId() {
        for(p in Provider.entries) {
            val request=Urgency.request(AiConfig(p,"local-key",p.endpoint,p.model,"other-personal-rules"),n,now,end,true)
            assertFalse(request.body.contains("other-personal-rules"))
            val last=JSONObject(request.body).getJSONArray("messages").let { it.getJSONObject(it.length()-1) }
            val payload=JSONObject(if(p==Provider.ANTHROPIC)
                last.getJSONArray("content").getJSONObject(0).getString("text") else last.getString("content"))
            assertEquals(4,payload.length()); assertTrue(payload.getBoolean("priority"))
            assertEquals(n.id,payload.getJSONObject("notification").getLong("id"))
            assertTrue(payload.getString("check_at")>payload.getString("now"))
            fun decision(text: String): Boolean {
                val value=JSONObject.quote(text)
                val response=if(p==Provider.ANTHROPIC)
                    """{"stop_reason":"end_turn","content":[{"type":"text","text":$value}]}"""
                else """{"choices":[{"finish_reason":"stop","message":{"content":$value}}]}"""
                return Urgency.confirmed(p,response,n.id)
            }
            assertTrue(decision("""{"id":17,"urgent":true}"""))
            assertFalse(decision("""{"id":17,"urgent":false}"""))
            listOf("""{"id":17,"urgent":"true"}""","""{"id":"17","urgent":true}""",
                """{"id":18,"urgent":true}""","""{"id":17,"urgent":true,"reply":"fake"}""").forEach {
                assertThrows(AppFailure::class.java) { decision(it) }
            }
        }
    }

    @Test fun explicitTomorrowCanStillBeBeforeAMidnightCheck() {
        val late=Instant.parse("2026-10-10T23:50:00Z").toEpochMilli()
        fun early(body: String)=Urgency.candidate(n.copy(at=late,body=body),late+30*60_000,false,ZoneOffset.UTC)
        assertTrue(early("明天凌晨 00:05 前请确认订单"))
        assertTrue(early("请明天凌晨十二点一刻前发我"))
        assertTrue(early("Please reply tomorrow by 12:10 am"))
        assertFalse(early("明天 00:20 前请确认"))
        assertFalse(early("明天 23:55 截止"))
        assertFalse(early("后天 00:05 前请确认"))
    }
}
