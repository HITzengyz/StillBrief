package com.focusinbox.app

import org.json.JSONException
import java.security.GeneralSecurityException

enum class FilterLevel { NORMAL, MORE, LESS;
    companion object {
        fun read(value: String?) = entries.firstOrNull { it.name == value } ?: NORMAL
    }
}

/** Preserve the user's text separately. Presets never rewrite that text or the mandatory rules. */
fun filterPrompt(text: String, groups: FilterLevel, mail: FilterLevel, language: UiLanguage): String {
    if(groups == FilterLevel.NORMAL && mail == FilterLevel.NORMAL) return text
    val en = language == UiLanguage.ENGLISH
    return buildList {
        if(text.isNotBlank()) add(text)
        if(groups == FilterLevel.MORE) add(if(en) "Also keep relevant group plans, even without a mention." else "群聊里的相关安排即使没有点名也尽量保留。")
        if(groups == FilterLevel.LESS) add(if(en) "Prioritize direct mentions and requests for my reply in group chats." else "群聊优先保留点名或明确要我回复的消息。")
        if(mail == FilterLevel.MORE) add(if(en) "Also keep useful SMS and email updates, such as delivery progress." else "短信和邮件也尽量保留物流进度等有用更新。")
        if(mail == FilterLevel.LESS) add(if(en) "Prioritize SMS and email that require my action or contain a code or deadline." else "短信和邮件优先保留需要操作、有验证码或截止时间的内容。")
    }.joinToString("\n")
}

internal data class TestStamp(val at: Long = System.currentTimeMillis(), val error: String = "") {
    val passed get() = error.isEmpty()
}
internal enum class TestMode { ANALYSIS, REMINDER, BOTH }
internal data class TestResult(val analysis: TestStamp? = null, val delivery: TestStamp? = null)

/** This runner has no reference to the inbox, timer, or batch queue. Never send custom rules in a test. */
internal object SettingsCheck {
    fun run(mode: TestMode, config: RunConfig,
            analyze: (AiConfig,List<Notice>) -> Selection,
            deliver: (RunConfig,String) -> Unit,
            active: () -> Boolean = { true }): TestResult {
        val source = config.ai
        val en = source.language == UiLanguage.ENGLISH
        val demo = Notice(1, "sample", "sample.chat", "Chat", if(en) "Alex" else "张三",
            if(en) "Could you confirm our meeting at 3 pm tomorrow?" else "明天下午三点开会，能确认下时间吗？",
            System.currentTimeMillis(), "private")
        var summary = if(en) "Test reminder from StillBrief." else "这是一条来自息间的测试提醒。"
        val ai = if(mode == TestMode.REMINDER) null else attempt(false) {
            val test = AiConfig(source.provider, source.key, source.endpoint, source.model, "", source.language)
            val selection = analyze(test, listOf(demo))
            demand(demo.id in selection.ids && selection.message.isNotBlank(), ErrorCode.MODEL_MESSAGE)
            summary = (if(en) "StillBrief test · " else "息间测试 · ") + selection.message
        }
        if(mode == TestMode.ANALYSIS || ai?.passed == false || !active()) return TestResult(ai)
        return TestResult(ai, attempt(true) { deliver(config,summary) })
    }
    private fun attempt(sending: Boolean, action: () -> Unit): TestStamp {
        val error = try {
            action()
            ""
        } catch(e: AppFailure) { e.code.encoded(e.number) }
          catch(e: RemoteFailure) { e.code.encoded(e.number) }
          catch(_: SendUncertain) { ErrorCode.SEND_UNCERTAIN.encoded() }
          catch(_: JSONException) { ErrorCode.MODEL_FORMAT.encoded() }
          catch(_: GeneralSecurityException) { ErrorCode.SEND_CONFIG.encoded() }
          catch(_: IllegalArgumentException) { (if(sending) ErrorCode.SEND_CONFIG else ErrorCode.ANALYSIS_FAILED).encoded() }
        return TestStamp(error = error)
    }
}
