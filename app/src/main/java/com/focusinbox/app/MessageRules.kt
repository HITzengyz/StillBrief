package com.focusinbox.app

import java.time.Instant
import java.time.ZoneId

/** The title, if set, names a conversation. Keywords are alternatives within that scope. */
internal data class NoticeMatch(val pkg: String, val app: String, val title: String, val keywords: String) {
    val words=keywords.split(',', '，', '、', '\n').map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val valid get() = title.isNotBlank() || words.isNotEmpty()
    fun matches(n: Notice): Boolean = valid && (pkg.isEmpty() || n.pkg==pkg) &&
        (title.isBlank() || n.title.trim().equals(title.trim(),ignoreCase=true)) &&
        (words.isEmpty() || words.any { n.body.contains(it,true) || n.title.contains(it,true) })
}

internal enum class Feedback { KEEP, TODAY, MUTE, MENTIONS }

private val mentionsMe=Regex("""(?:@|＠)(?:了?[我你]|所有人|全体成员|大家|(?:all|everyone|you|me)\b)|提(?:到|及)了?[我你]|\bmentioned you\b""",RegexOption.IGNORE_CASE)
internal fun NoticeMatch.isGroup(n: Notice)=n.kind=="group" && title.isNotBlank() && pkg==n.pkg &&
    n.title.trim().equals(title.trim(),ignoreCase=true)
internal fun NoticeMatch.mentioned(n: Notice): Boolean {
    val text=n.body.replace('＠','@')
    return mentionsMe.containsMatchIn(text) || words.any {
        val name=it.trimStart('@','＠').trim()
        name.isNotEmpty() && Regex("""(?<![A-Za-z0-9_])@"""+Regex.escape(name)+"""(?![\p{L}\p{N}_])""",
            RegexOption.IGNORE_CASE).containsMatchIn(text)
    }
}

internal data class MessageRule(val match: NoticeMatch,val action: Feedback,val id: Long=0,
    val startsAt: Long=0,val expiresAt: Long=0) {
    fun applies(n: Notice)=(expiresAt==0L || n.at in startsAt until expiresAt) &&
        (if(action==Feedback.MENTIONS) match.isGroup(n) else match.matches(n))

    companion object {
        fun today(match: NoticeMatch,now: Long,zone: ZoneId=ZoneId.systemDefault()): MessageRule {
            val day=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            return MessageRule(match,Feedback.TODAY,startsAt=day.atStartOfDay(zone).toInstant().toEpochMilli(),
                expiresAt=day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        }
    }
}

/** Apply explicit local choices before merging or requesting an AI summary. Originals stay in history. */
internal fun applyFeedback(notices: List<Notice>,orderedRules: List<MessageRule>): List<Notice> {
    if(orderedRules.isEmpty()) return notices
    return notices.mapNotNull { n ->
        val rule=orderedRules.firstOrNull { it.applies(n) }
        when(rule?.action) {
            Feedback.MENTIONS -> if(rule.match.mentioned(n)) n.copy(forceKeep=true) else null
            Feedback.KEEP -> n.copy(forceKeep=true)
            Feedback.TODAY,Feedback.MUTE -> null
            null -> n
        }
    }
}
