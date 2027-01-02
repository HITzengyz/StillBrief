package com.focusinbox.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class MessagePlansTest {
    private val n=Notice(31,"n","chat","微信","老师","明天下午三点组会，准备实验结果",
        LocalDate.parse("2026-12-31").zero()+86399000L,kind="private")
    private val summary="明天 15:00 组会，准备实验结果。"
    private fun suggestion()=JSONObject().put("source",31).put("title","组会")
        .put("date","2027-01-01").put("start","15:00").put("end","")
    private fun parse(items:JSONArray,source:Notice=n):Selection {
        val output=JSONObject().put("selected_ids",JSONArray().put(31)).put("message",summary).put("suggestions",items)
        return Policy.parse(output.toString(),listOf(source))
    }
    @Test fun proposalsAreBoundToVisibleItemsAndNoNewInferenceIsNeeded() {
        assertEquals("2026-12-31",n.json().getString("local_date"))
        val task=suggestion().put("title","准备实验结果").put("date","").put("start","")
        val result=parse(JSONArray().put(suggestion()).put(task).put(suggestion()))
        assertEquals(2,result.suggestions.size)
        assertEquals("15:00",result.suggestions[0].start)
        assertEquals("",result.suggestions[1].start)
        assertEquals(2,result.suggestions.map { it.id }.toSet().size)
        assertFalse(result.suggestions.first().json().has("source"))
        val combined=Policy.combine(UiLanguage.CHINESE,listOf(n),listOf(result,Selection(emptySet(),"")))
        assertEquals(result.suggestions,combined.suggestions)
    }
    @Test fun malformedOptionalHintsDoNotBreakAnOtherwiseValidBrief() {
        listOf(suggestion().put("source",32),suggestion().put("source","31"),
            suggestion().put("title","不在摘要里的内容"),suggestion().put("start","25:00"),
            suggestion().put("end","14:30"),suggestion().put("date","2027-02-29")).forEach {
            val result=parse(JSONArray().put(it))
            assertTrue(result.suggestions.isEmpty())
            assertEquals(summary,result.message)
        }
        assertTrue(parse(JSONArray().put(suggestion()),n.copy(body="登录验证码 358264")).suggestions.isEmpty())
        assertTrue(Policy.parse("""{"selected_ids":[31],"message":"开会"}""",listOf(n)).suggestions.isEmpty())
    }
}
