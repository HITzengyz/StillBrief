package com.focusinbox.app

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.EditText
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class UrgentFlowTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext
    private val n=Notice(key="msg",pkg="chat",app="Chat",title="Lab",body="现在方便来一下办公室吗？",at=2000,kind="private")
    private val match=NoticeMatch("chat","Chat","Lab","")
    private fun checkStore(test: (Store,Settings)->Unit) {
        val file="urgent-test.db"
        val prefs=c.getSharedPreferences("urgent-test",Context.MODE_PRIVATE)
        c.deleteDatabase(file); prefs.edit().clear().commit()
        try {
            val s=Settings(c,"urgent-test")
            assertFalse(s.urgentAlerts); assertTrue(s.urgentNames.isEmpty())
            s.enabled=true; s.urgentAlerts=true
            Store(c,file,emptySet()) { DeliveryTarget.LOCAL }.use { test(it,s) }
        } finally { prefs.edit().clear().commit(); c.deleteDatabase(file) }
    }

    @Test fun urgentDecisionRoutesOnlyLatestMessageToPresetAndNeverRepeatsAtDeadline()=checkStore { db,s ->
        val plan=FocusPreset(0,"Lab",35,FocusMode.LOOP,DeliveryTarget.FEISHU)
        val t=db.startFocus(35,plan.mode,1000,plan)
        s.urgentNames=setOf(n.title)
        val id=db.accept(n.copy(body="old text\n"+n.body),n,true,s.urgentNames).urgentId!!
        assertEquals(1L,db.pendingCount())
        val b=db.checkUrgency(id,s,{ 3000L }) { _,received,at,end,priority ->
            assertEquals(t.end,end); assertEquals(3000L,at)
            assertTrue(priority); assertEquals(n.body,received.body); true
        }!!
        val alert=db.get(b)!!
        assertTrue(alert.urgentNow); assertFalse(alert.watchNow); assertEquals("READY",alert.state)
        assertEquals(DeliveryTarget.FEISHU,alert.target)
        assertEquals("Chat · Lab\n"+n.body,alert.message)
        assertNull(db.checkUrgency(id,s,{ 4000L }) { _,_,_,_,_ -> error("already claimed") })
        assertNull(db.accept(n.copy(body="updated transcript",at=4500),n,true,s.urgentNames).urgentId)
        assertEquals(0L,db.pendingCount()); assertEquals(t,db.timer())
        assertTrue(db.transition(b,"READY","DONE"))
        db.advanceTimer(t.token,t.end)
        assertEquals(1L,db.timer().completedRounds)
        assertTrue(db.claimableBatches().isEmpty()); assertEquals(1,db.batches().size)
    }

    @Test fun refusalOfflineAndInvalidResponsesStayInTheNormalSummary()=checkStore { db,s ->
        val t=db.startFocus(1,FocusMode.SINGLE,1000)
        for(i in 1..4) {
            val incoming=n.copy(key="k$i",body=n.body+i)
            val id=db.accept(incoming,incoming,true,emptySet()).urgentId!!
            assertNull(db.checkUrgency(id,s,{ 3000L }) { _,_,_,_,_ ->
                when(i) {
                    1 -> false
                    2 -> throw RemoteFailure(ErrorCode.NETWORK)
                    3 -> throw AppFailure(ErrorCode.MODEL_ID)
                    else -> throw org.json.JSONException("bad response")
                }
            })
        }
        assertEquals(4L,db.pendingCount())
        db.advanceTimer(t.token,t.end)
        val normal=db.claimAnalysis(db.claimableBatches().single().id)!!
        assertEquals(4,normal.size); assertTrue(normal.none { it.forceKeep })
    }

    @Test fun earlierManualAnalysisPauseRuleOrChangedConsentWinsWhileJudging() {
        for(change in 0..5) checkStore { db,s ->
            val t=db.startFocus(1,FocusMode.LOOP,1000)
            val id=db.accept(n,n,true,emptySet()).urgentId!!
            val result=db.checkUrgency(id,s,{ 3000L }) { _,_,_,_,_ ->
                when(change) {
                    0 -> db.createBatch(3100)
                    1 -> db.pauseFocus(3200)
                    2 -> db.saveRule(MessageRule(match,Feedback.MUTE))
                    3 -> s.urgentAlerts=false
                    4 -> db.advanceTimer(t.token,t.end)
                    else -> db.addFilter("app",n.pkg,n.app)
                }
                true
            }
            assertNull(result)
            assertTrue(db.batches().none { it.direct })
        }
    }

    @Test fun theWatchCodesMutedMessagesAndPausedTimersNeverAskTwice()=checkStore { db,_ ->
        db.startFocus(1,FocusMode.SINGLE,1000)
        assertNull(db.accept(n,n,true).urgentId)
        fun post(message: Notice): Store.Intake=db.accept(message,message,true,emptySet())
        assertNull(post(n.copy(key="code",body="请立即使用验证码 123456")).urgentId)
        assertNull(post(n.copy(key="early",sourceTime=990)).urgentId)
        db.saveWatch(FocusWatch(match,1200,0,true))
        val hit=post(n.copy(key="watch"))
        assertNull(hit.urgentId); assertTrue(db.get(hit.immediate!!)!!.watchNow)
        db.saveWatch(null)
        val rule=db.saveRule(MessageRule(match,Feedback.MUTE))
        assertNull(post(n.copy(key="mute")).urgentId)
        db.removeRule(rule)
        db.pauseFocus(2400)
        assertNull(post(n.copy(key="paused",at=2600)).urgentId)
    }

    @Test fun failedEarlySendRejoinsThisRoundButAnUncertainSendDoesNot()=checkStore { db,s ->
        val t=db.startFocus(1,FocusMode.LOOP,1000)
        fun make(key: String): Long {
            val item=n.copy(key=key)
            val id=db.accept(item,item,true,emptySet()).urgentId!!
            return db.checkUrgency(id,s,{ 3000L }) { _,_,_,_,_ -> true }!!
                .also { assertTrue(db.transition(it,"READY","SENDING")) }
        }
        val failed=make("failed")
        assertTrue(db.deferUrgent(failed,3200)); assertNull(db.get(failed))
        val unknown=make("unknown")
        assertTrue(db.transition(unknown,"SENDING","UNCERTAIN"))
        assertFalse(db.deferUrgent(unknown,3400))
        assertFalse(db.retry(unknown,DeliveryTarget.FEISHU))
        db.advanceTimer(t.token,t.end)
        assertEquals("failed",db.claimAnalysis(db.claimableBatches().single().id)!!.single().key)
    }

    @Test fun userMustConfirmBeforeExtraRequestsAndCanRemoveNames() {
        val s=Settings(c)
        val enabled=s.urgentAlerts
        val names=s.urgentNames
        s.urgentAlerts=false; s.urgentNames=emptySet()
        val a=ins.startActivitySync(Intent(c,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        fun tap(id: Int)=a.content.findViewById<View>(id).performClick()
        try {
            ins.runOnMainSync {
                a.show(2); tap(R.id.urgent_settings)
                tap(R.id.urgent_toggle); assertFalse(s.urgentAlerts)
                a.activeTestDialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
            }
            ins.waitForIdleSync()
            ins.runOnMainSync {
                assertFalse(s.urgentAlerts)
                tap(R.id.urgent_toggle); a.activeTestDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            ins.waitForIdleSync()
            ins.runOnMainSync {
                assertTrue(s.urgentAlerts)
                tap(R.id.urgent_add)
                val dialog=a.activeTestDialog()
                dialog.findViewById<EditText>(R.id.urgent_name).setText("  Alex ")
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                assertEquals(setOf("Alex"),s.urgentNames)
                tap(R.id.urgent_remove); assertTrue(s.urgentNames.isEmpty())
                tap(R.id.urgent_toggle); assertFalse(s.urgentAlerts)
            }
        } finally {
            ins.runOnMainSync { a.finish() }
            s.urgentAlerts=enabled; s.urgentNames=names
        }
    }

    @Test fun queuedUrgentRechecksPauseAndFiltersWhenClaimed() {
        for(change in 0..2) checkStore { db,s ->
            db.startFocus(1,FocusMode.LOOP,1000)
            val id=db.accept(n,n,true,emptySet()).urgentId!!
            val batch=db.checkUrgency(id,s,{ 3000L }) { _,_,_,_,_ -> true }!!
            val ready=db.get(batch)!!
            when(change) {
                0 -> db.pauseFocus(3200)
                1 -> db.addFilter("app",n.pkg,n.app)
                2 -> db.saveRule(MessageRule(match,Feedback.MUTE))
            }
            assertFalse(db.claimDelivery(ready,false,3300))
            assertNull(db.get(batch))
            assertFalse(db.claimDelivery(ready,false,3301))
            db.stopFocus(4000)
            val messages=db.claimableBatches().flatMap { db.claimAnalysis(it.id).orEmpty() }
            assertEquals(if(change==0) listOf(id) else emptyList<Long>(),messages.map { it.id })
        }
    }

    @Test fun mutedQueuedUrgentCannotReturnToADifferentRound()=checkStore { db,s ->
        val t=db.startFocus(1,FocusMode.LOOP,1000)
        val id=db.accept(n,n,true,emptySet()).urgentId!!
        val batch=db.checkUrgency(id,s,{ 3000L }) { _,_,_,_,_ -> true }!!
        db.advanceTimer(t.token,t.end)
        db.saveRule(MessageRule(match,Feedback.MUTE))
        assertFalse(db.claimDelivery(db.get(batch)!!,false,t.end+1))
        assertEquals("EMPTY",db.get(batch)!!.state)
        assertEquals("",db.get(batch)!!.message)
        assertEquals(0L,db.pendingCount())
    }
}
