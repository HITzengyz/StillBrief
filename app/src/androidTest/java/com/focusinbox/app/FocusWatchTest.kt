package com.focusinbox.app

import android.content.Intent
import android.view.View
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class FocusWatchTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext
    private val match=NoticeMatch("chat","Chat","Lab","time,meeting")
    private val watch=FocusWatch(match,1000,0,true)
    private val incoming=Notice(key="chat",pkg="chat",app="Chat",title="Lab",body="Meeting at 4",at=2000,kind="group")
    private fun checkStore(target: DeliveryTarget=DeliveryTarget.LOCAL,action:(Store)->Unit) {
        val name="focus-watch.db"
        c.deleteDatabase(name)
        try { Store(c,name,emptySet()) { target }.use(action) }
        finally { c.deleteDatabase(name) }
    }
    @Test fun eligibleLatestMessageIsReadyOnceAndNotQueuedAgainAtTheDeadline() {
        DeliveryTarget.entries.forEach { target -> checkStore(target) { db ->
            db.saveWatch(watch)
            assertFalse(db.accept(incoming,incoming,true).collected)
            val timer=db.startFocus(1,FocusMode.LOOP,1500)
            val transcript=incoming.copy(body="Previous private text\n"+incoming.body)
            val result=db.accept(transcript,incoming,true)
            val batch=db.get(result.immediate!!)!!
            assertTrue(result.collected); assertTrue(batch.watchNow)
            assertEquals("READY",batch.state)
            assertFalse(db.focusReport().busy); assertFalse(db.hasPendingSummary(timer.roundId))
            assertEquals(target,batch.target)
            assertEquals("Chat · Lab\nMeeting at 4",batch.message)
            assertEquals(incoming.body,db.notices(batch.id).single().body)
            assertEquals(timer,db.timer()); assertNull(db.lastFocusCheck())
            assertFalse(db.accept(transcript.copy(sourceTime=2500),incoming.copy(sourceTime=2500),true).collected)
            assertEquals(0L,db.pendingCount())
            assertTrue(db.transition(batch.id,"READY","DONE"))
            val reply=incoming.copy(body="Thanks",at=3000)
            assertNull(db.accept(transcript.copy(body=transcript.body+"\nThanks",at=3000),reply,true).immediate)
            assertTrue(db.advanceTimer(timer.token,timer.end))
            val next=db.claimableBatches().single()
            assertEquals("QUEUED",next.state)
            assertEquals(listOf("Thanks"),db.claimAnalysis(next.id)!!.map { it.body })
            assertNull(db.focusWatch(timer.end))
            assertEquals(1L,db.timer().completedRounds)
        } }
    }
    @Test fun hiddenMessagesCodesOldMentionsAndNonMatchesNeverCauseAnInstantAlert()=checkStore { db ->
        db.startFocus(10,FocusMode.SINGLE,900)
        db.saveWatch(watch)
        listOf(incoming.copy(hidden=true),incoming.copy(summary=true),incoming.copy(sourceTime=999),
            incoming.copy(body="Meeting OTP 123456"),incoming.copy(body="Meeting 验证码123456，验证码123457"),
            incoming.copy(title="Other"),incoming.copy(body="Lunch?")).forEachIndexed { i,n ->
            assertNull(db.accept(n.copy(key="row$i"),n.copy(key="row$i"),true).immediate)
        }
        db.saveRule(MessageRule(match,Feedback.MUTE))
        assertNull(db.accept(incoming,incoming,true).immediate)
        db.removeRule(db.messageRules().single().id)
        db.addFilter("app","chat","Chat")
        assertFalse(db.accept(incoming,incoming,true).collected)
        assertTrue(db.batches().isEmpty())
    }
    @Test fun aTimedWatchSpansLoopsButForcesOnlyEventsReceivedBeforeExpiry()=checkStore { db ->
        val t=db.startFocus(1,FocusMode.LOOP,1000)
        db.saveWatch(watch.copy(expiresAt=72_000,immediate=false))
        assertTrue(db.advanceTimer(t.token,t.end))
        val n=incoming.copy(at=71_999)
        assertNull(db.accept(n,n,true).immediate)
        val later=incoming.copy(key="next",at=72_000)
        assertNull(db.accept(later,later,true).immediate)
        assertNull(db.focusWatch(72_000))
        val notices=db.claimAnalysis(db.createBatch(80_000)!!)!!
        assertEquals(listOf(true,false),notices.map { it.forceKeep })
        val result=Policy.parse("""{"selected_ids":[],"message":""}""",notices)
        assertEquals(setOf(notices.first().id),result.ids)
    }
    @Test fun retryingAnInstantAlertCannotSendTheOriginalToAnotherDestination()=checkStore { db ->
        db.startFocus(5,FocusMode.SINGLE,1000)
        db.saveWatch(watch)
        val id=db.accept(incoming,incoming,true).immediate!!
        assertTrue(db.transition(id,"READY","SEND_FAILED"))
        assertEquals(id,db.focusReport().issue!!.id)
        assertFalse(db.retry(id,DeliveryTarget.FEISHU))
        assertTrue(db.retry(id))
        assertEquals("READY",db.get(id)!!.state)
        assertEquals(DeliveryTarget.LOCAL,db.get(id)!!.target)
    }
    @Test fun pauseStillListensAndEarlyStopExpiresAnOpenRoundWatch()=checkStore { db ->
        db.startFocus(1,FocusMode.LOOP,1000)
        db.saveWatch(watch)
        db.pauseFocus(1500)
        assertNotNull(db.accept(incoming,incoming,true).immediate)
        db.stopFocus(2500)
        assertNull(db.focusWatch(2500)); assertTrue(db.timer().state=="IDLE")
        assertEquals(0L,db.pendingCount())
        assertEquals(1,db.batches().size)
        assertEquals(0,db.lastFocusCheck()!!.count)
    }
    @Test fun aSharedChatNotificationDoesNotReintroduceSentTextAtTheNextBoundary()=checkStore { db ->
        val t=db.startFocus(1,FocusMode.LOOP,1000)
        db.saveWatch(watch.copy(expiresAt=t.end+20_000))
        val first=db.accept(incoming,incoming,true).immediate!!
        assertTrue(db.transition(first,"READY","DONE"))
        assertTrue(db.advanceTimer(t.token,t.end))
        val repost=incoming.copy(at=t.end+100,sourceTime=t.end+100)
        assertFalse(db.accept(repost,repost,true).collected)
        val reply=incoming.copy(body="Thanks",at=t.end+200)
        assertTrue(db.accept(reply.copy(body=incoming.body+"\nThanks"),reply,true).collected)
        val again=incoming.copy(at=t.end+300)
        assertNotNull(db.accept(again.copy(body="Thanks\n"+again.body),again,true).immediate)
        val batch=db.createBatch(t.end+500)!!
        assertEquals(listOf("Thanks"),db.claimAnalysis(batch)!!.map { it.body })
        db.removeLatest(again.key)
        assertNotNull(db.accept(again.copy(at=t.end+600),again,true).immediate)
    }

    @Test fun timeOfDayCannotSilentlyWrapToTomorrow() {
        val now=Instant.parse("2026-12-29T13:00:00Z").toEpochMilli()
        assertEquals(now+5*3600000,watchDeadline(2,"18:00",now,ZoneOffset.UTC))
        assertEquals(now+5*3600000,watchDeadline(2,"1800",now,ZoneOffset.UTC))
        listOf("","13:00","9:30","24:01","04:69").forEach { assertNull(watchDeadline(2,it,now,ZoneOffset.UTC)) }
    }
    @Test fun homeEntrySavesAndCancelsWithoutStartingTheTimer() {
        val a=ins.startActivitySync(Intent(c,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        Store(c).use { db ->
            val old=db.focusWatch()
            try {
                val timer=db.timer()
                ins.runOnMainSync {
                    a.findViewById<View>(R.id.focus_watch).performClick()
                    a.content.findViewById<EditText>(R.id.rule_words_input).setText("meeting")
                    a.pageActions.findViewById<View>(R.id.settings_save).performClick()
                }
                assertEquals("meeting",db.focusWatch()!!.match.keywords)
                ins.runOnMainSync {
                    a.findViewById<View>(R.id.focus_watch).performClick()
                    a.content.findViewById<View>(R.id.watch_stop).performClick()
                }
                assertNull(db.focusWatch())
                assertEquals(timer,db.timer())
            } finally { db.saveWatch(old); ins.runOnMainSync { a.finish() } }
        }
    }
}
