package com.focusinbox.app

import android.content.ContentValues

internal enum class Vote { IMPORTANT, NOISE }

internal const val FEEDBACK_THRESHOLD=3
internal data class VoteResult(val count: Int,val suggest: Feedback?)

/** Count deliberate feedback only. No opens, swipes, read receipts or message text are stored here. */
internal fun Store.voteOf(id: Long): Vote?=readableDatabase.rawQuery(
    "SELECT choice FROM reminder_feedback WHERE noticeId=?",arrayOf(id.toString())
).use { if(it.moveToFirst()) Vote.valueOf(it.getString(0)) else null }

internal fun Notice.canRate()=id>0 && !hidden && !summary && body.isNotBlank() &&
    !VerificationCodes.containsCode(title,body)
internal fun Notice.hasConversation()=title.isNotBlank() && !NotificationCandidates.placeholder(title,app)

internal fun Store.recordVote(n: Notice,vote: Vote?): VoteResult?=transaction {
    val db=writableDatabase
    if(vote==null) {
        db.delete("reminder_feedback","noticeId=?",arrayOf(n.id.toString()))
        return@transaction VoteResult(0,null)
    }
    if(!n.canRate() || !n.hasConversation() || isFiltered(n)) return@transaction null
    val exists=db.rawQuery("""SELECT 1 FROM notices n JOIN batches b ON n.batch=b.id
        WHERE n.id=? AND b.state IN ('DONE','EMPTY') AND b.instantKey=''
        AND NOT EXISTS(SELECT 1 FROM watch_hits h WHERE h.batchId=b.id)""",arrayOf(n.id.toString())).use { it.moveToFirst() }
    if(!exists) return@transaction null
    if(voteOf(n.id)!=vote) db.replaceOrThrow("reminder_feedback",null,ContentValues().apply {
        put("noticeId",n.id); put("choice",vote.name)
    })
    val count=db.rawQuery("""SELECT f.choice FROM reminder_feedback f JOIN notices n ON n.id=f.noticeId
        WHERE n.pkg=? AND trim(n.title)=? COLLATE NOCASE AND n.kind=?
        ORDER BY f.id DESC LIMIT $FEEDBACK_THRESHOLD""",arrayOf(n.pkg,n.title.trim(),n.kind)).use { c ->
        var hits=0
        while(c.moveToNext() && c.getString(0)==vote.name) hits++
        hits
    }
    val suggestion=when {
        count<FEEDBACK_THRESHOLD -> null
        vote==Vote.IMPORTANT -> Feedback.KEEP
        n.kind=="group" -> Feedback.MENTIONS
        else -> Feedback.MUTE
    }
    VoteResult(count,suggestion)
}
