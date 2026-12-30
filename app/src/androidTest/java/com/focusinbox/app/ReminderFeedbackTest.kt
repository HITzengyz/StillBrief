package com.focusinbox.app

import android.app.AlertDialog
import android.content.Intent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class ReminderFeedbackTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext
    private val item=Notice(key="room",pkg="feedback-chat",app="Chat",title="Study group",body="Snack run",at=2000,kind="group")

    private fun isolated(test: (Store)->Unit) {
        val name="reminder-feedback.db"
        c.deleteDatabase(name)
        try { Store(c,name,emptySet()) { DeliveryTarget.LOCAL }.use(test) }
        finally { c.deleteDatabase(name) }
    }

    private fun examples(db: Store,vararg rows: Notice): List<Notice> {
        val at=System.currentTimeMillis()-30_000
        db.startFocus(35,FocusMode.SINGLE,at)
        rows.forEachIndexed { i,n -> assertTrue(db.insert(n.copy(key="n$i",at=at+i+1))) }
        db.stopFocus(at+10_000)
        val b=db.batches().first()
        assertTrue(db.transition(b.id,"QUEUED","EMPTY"))
        return db.notices(b.id)
    }

    @Test fun threeDistinctRatingsInOneConversationOnlySuggestAndNeverActivate()=isolated { db ->
        val n=examples(db,item,item.copy(body="B"),item.copy(body="C"),
            item.copy(kind="private"),item.copy(title="Class"),item.copy(pkg="another"))
        repeat(3) { assertEquals(VoteResult(1,null),db.recordVote(n[0],Vote.NOISE)) }
        for(index in 3..5) assertEquals(VoteResult(1,null),db.recordVote(n[index],Vote.NOISE))
        assertEquals(VoteResult(2,null),db.recordVote(n[1],Vote.NOISE))
        assertEquals(VoteResult(3,Feedback.MENTIONS),db.recordVote(n[2],Vote.NOISE))
        assertTrue(db.messageRules().isEmpty())
        assertEquals(VoteResult(1,null),db.recordVote(n[2],Vote.IMPORTANT))
        assertEquals(VoteResult(2,null),db.recordVote(n[0],Vote.IMPORTANT))
        assertEquals(VoteResult(3,Feedback.KEEP),db.recordVote(n[1],Vote.IMPORTANT))
        assertTrue(db.messageRules().isEmpty())
        assertEquals(VoteResult(0,null),db.recordVote(n[0],null))
        assertNull(db.voteOf(n[0].id))
        assertEquals(VoteResult(2,null),db.recordVote(n[1],Vote.IMPORTANT))
        assertTrue(db.clear())
        assertNull(db.voteOf(n[1].id)); assertNull(db.recordVote(n[2],Vote.NOISE))
    }

    @Test fun ambiguousTitlesHiddenTextCodesAndExcludedNotificationsCannotTrainRules()=isolated { db ->
        val n=examples(db,item.copy(title="Chat"),item.copy(title=""),item.copy(hidden=true),
            item.copy(summary=true),item.copy(body="验证码 123456"),item.copy(body="hidden"))
        db.addFilter("body",item.pkg,item.app,"hidden")
        n.forEach { assertNull(db.recordVote(it,Vote.IMPORTANT)) }
        assertTrue(db.messageRules().isEmpty())
    }

    @Test fun pruningDeletesAssociatedVotesButKeepsConfirmedRules()=isolated { db ->
        val notes=examples(db,*Array(3) { item.copy(kind="mail",body="Mail $it") })
        notes.forEachIndexed { i,n ->
            val vote=db.recordVote(n,Vote.NOISE)!!
            assertEquals(if(i==2) Feedback.MUTE else null,vote.suggest)
        }
        val saved=MessageRule(NoticeMatch(item.pkg,item.app,item.title,""),Feedback.MUTE)
        db.saveRule(saved)
        db.writableDatabase.execSQL("UPDATE batches SET created=0")
        db.prune()
        assertNull(db.voteOf(notes.first().id))
        assertEquals(Feedback.MUTE,db.messageRules().single().action)
    }

    @Test fun previousMentionInsideAnExpandedNotificationDoesNotPromoteANewerChat()=isolated { db ->
        db.saveRule(MessageRule(NoticeMatch(item.pkg,item.app,item.title,""),Feedback.MENTIONS))
        db.startFocus(1,FocusMode.SINGLE,1000)
        val mention=item.copy(body="有人@我 明天开会")
        assertTrue(db.insert(mention))
        assertTrue(db.accept(item.copy(body=mention.body+"\n"+item.body,at=2200),item,false).collected)
        val id=db.createBatch(3000)!!
        assertEquals(2,db.notices(id).size)
        val retained=db.claimAnalysis(id)!!.single()
        assertTrue(retained.forceKeep); assertEquals(mention.body,retained.body)
    }

    @Test fun skippedMessagesOfferAnEditableRuleOnlyAfterTheThirdRating() {
        TimerEngine.rest(c)
        Store(c).use { db ->
            assertTrue(db.clear())
            val n=examples(db,item,item.copy(body="B"),item.copy(body="C"))
            db.recordVote(n[1],Vote.NOISE); db.recordVote(n[2],Vote.NOISE)
            val old=db.messageRules().map { it.id }.toSet()
            val a=ins.startActivitySync(Intent(c,MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            fun tap(id: Int) { ins.runOnMainSync { a.activeTestDialog().findViewById<View>(id).performClick() }; ins.waitForIdleSync() }
            try {
                ins.runOnMainSync { a.openSummaries(); a.content.findViewById<View>(R.id.summary_feedback).performClick() }
                tap(R.id.feedback_item); tap(R.id.feedback_noise)
                assertEquals(old,db.messageRules().map { it.id }.toSet())
                ins.runOnMainSync {
                    val dialog=a.activeTestDialog()
                    assertNotNull(dialog.findViewById<TextView>(R.id.feedback_offer))
                    assertEquals(item.title,dialog.findViewById<EditText>(R.id.rule_title_input).text.toString())
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
                }
                ins.waitForIdleSync()
                assertEquals(old,db.messageRules().map { it.id }.toSet())
                ins.runOnMainSync { a.askFeedback(n[0]) }
                tap(R.id.feedback_noise)
                ins.runOnMainSync {
                    val dialog=a.activeTestDialog()
                    dialog.findViewById<EditText>(R.id.rule_words_input).setText("Alex")
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                }
                val saved=db.messageRules().single { it.id !in old }
                assertEquals(Feedback.MENTIONS,saved.action)
                assertEquals("Alex",saved.match.keywords)
                assertTrue(applyFeedback(n,listOf(saved)).isEmpty())
                assertTrue(applyFeedback(listOf(item.copy(body="@Alex hello")),listOf(saved)).single().forceKeep)
                ins.runOnMainSync { a.askFeedback(n[0]); a.activeTestDialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick() }
                ins.waitForIdleSync()
                assertNull(db.voteOf(n[0].id)); assertTrue(db.messageRules().contains(saved))
            } finally {
                ins.runOnMainSync { a.finish() }
                db.messageRules().filter { it.id !in old }.forEach { db.removeRule(it.id) }
                db.clear()
            }
        }
    }
}
