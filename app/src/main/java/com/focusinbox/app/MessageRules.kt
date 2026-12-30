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

internal enum class Feedback { KEEP, TODAY, MUTE }

internal data class MessageRule(val match: NoticeMatch,val action: Feedback,val id: Long=0,
    val startsAt: Long=0,val expiresAt: Long=0) {
    fun applies(n: Notice)=(expiresAt==0L || n.at in startsAt until expiresAt) && match.matches(n)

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
        when(orderedRules.firstOrNull { it.applies(n) }?.action) {
            Feedback.KEEP -> n.copy(forceKeep=true)
            Feedback.TODAY,Feedback.MUTE -> null
            null -> n
        }
    }
}
