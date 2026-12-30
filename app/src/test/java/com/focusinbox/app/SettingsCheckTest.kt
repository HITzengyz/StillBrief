package com.focusinbox.app

import org.junit.Assert.*
import org.junit.Test

class SettingsCheckTest {
    private val ai=AiConfig(Provider.OPENAI,"synthetic","https://example.com/chat","test-model","private preferences")
    private val remote=RunConfig(true,ai,"https://open.feishu.cn/open-apis/bot/v2/hook/demo","demo-sign",DeliveryTarget.FEISHU)

    @Test fun emptyBotLinkCannotBeSavedOrTestedAsARealDestination() {
        val prefix="https://open.feishu.cn/open-apis/bot/v2/hook/"
        assertFalse(Network.validUrl(prefix,true))
        assertFalse(Network.validUrl(prefix+"?id=missing",true))
        assertTrue(Network.validUrl(prefix+"example",true))
        assertTrue(Network.validUrl("https://open.larksuite.com/open-apis/bot/v2/hook/demo",true))
        assertFalse(Network.validUrl("https://example.com/open-apis/bot/v2/hook/demo",true))
    }

    @Test fun simulationUsesOnlySampleAndForwardsOnceToTheSelectedDestination() {
        val calls=mutableListOf<String>()
        val result=SettingsCheck.run(TestMode.BOTH,remote,{ config,records ->
            assertEquals("",config.prompt); assertEquals(ai.key,config.key)
            assertEquals(ai.provider,config.provider); assertEquals(ai.endpoint,config.endpoint)
            assertEquals(ai.model,config.model); assertTrue(records.single().hardKeep)
            assertEquals("张三",records.single().title)
            calls.add("analyze")
            Selection(setOf(records.single().id),"请确认会议。")
        },{ route,message ->
            assertSame(remote,route)
            assertEquals("息间测试 · 请确认会议。",message)
            calls.add("send")
        })
        assertEquals(listOf("analyze","send"),calls)
        assertTrue(result.analysis!!.passed); assertTrue(result.delivery!!.passed)
    }

    @Test fun connectionTestCannotSendAndReminderTestCannotReadAI() {
        var sent=0
        val check=SettingsCheck.run(TestMode.ANALYSIS,remote,{ _,_ -> Selection(setOf(1L),"OK") },{ _,_ -> fail() })
        assertNull(check.delivery); assertTrue(check.analysis!!.passed)
        val reminder=SettingsCheck.run(TestMode.REMINDER,remote,{ _,_ -> error("No AI expected") },{ _,message ->
            assertFalse(message.contains(ai.prompt)); sent++
        })
        assertNull(reminder.analysis); assertTrue(reminder.delivery!!.passed); assertEquals(1,sent)
    }

    @Test fun reportsAnalysisStageAndDoesNotSendAfterFailureOrNavigation() {
        val failed=SettingsCheck.run(TestMode.BOTH,remote,{ _,_ -> throw RemoteFailure(ErrorCode.HTTP,401) },{ _,_ -> fail() })
        assertEquals(ErrorCode.HTTP.encoded(401),failed.analysis?.error); assertNull(failed.delivery)
        val empty=SettingsCheck.run(TestMode.BOTH,remote,{ _,_ -> Selection(emptySet(),"") },{ _,_ -> fail() })
        assertEquals(ErrorCode.MODEL_MESSAGE.encoded(),empty.analysis?.error)
        val abandoned=SettingsCheck.run(TestMode.BOTH,remote,{ _,_ -> Selection(setOf(1L),"Ok") },{ _,_ -> fail() },{ false })
        assertTrue(abandoned.analysis!!.passed); assertNull(abandoned.delivery)
    }

    @Test fun uncertainSendStaysDistinctFromProviderFailureAndIsNeverRetried() {
        var attempts=0
        val result=SettingsCheck.run(TestMode.BOTH,remote,{ _,_ -> Selection(setOf(1L),"OK") },{ _,_ ->
            attempts++; throw SendUncertain()
        })
        assertTrue(result.analysis!!.passed)
        assertEquals(ErrorCode.SEND_UNCERTAIN.encoded(),result.delivery?.error); assertEquals(1,attempts)
    }

    @Test fun levelsPreserveFreeTextAndMandatorySelectionsInBothLanguages() {
        val original="  组会  "
        for(lang in UiLanguage.entries) {
            assertEquals(original,filterPrompt(original,FilterLevel.NORMAL,FilterLevel.NORMAL,lang))
            val prompt=filterPrompt(original,FilterLevel.LESS,FilterLevel.MORE,lang)
            assertEquals(original,prompt.lines().first())
            assertTrue(prompt.contains(if(lang==UiLanguage.ENGLISH) "group" else "群聊"))
            assertTrue(prompt.contains(if(lang==UiLanguage.ENGLISH) "SMS" else "短信"))
            val notice=Notice(1,"a","p","chat","Person","hi",1,kind="private")
            val kept=Policy.parse("""{"selected_ids":[],"message":""}""",listOf(notice,notice.copy(id=2,kind="missed_call")),lang)
            assertEquals(setOf(1L,2L),kept.ids)
        }
    }
}
