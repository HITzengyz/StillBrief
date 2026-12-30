package com.focusinbox.app

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class FeedbackTest {
    private val c get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun aMutedLineInChatHistoryDoesNotHideTheNextMessage() {
        val name="feedback-chat.db"
        c.deleteDatabase(name)
        try {
            Store(c,name,emptySet()).use { db ->
                db.startFocus(10,FocusMode.SINGLE,100)
                val ad=Notice(key="same",pkg="chat",app="WeChat",title="Lab",body="Sale",kind="group",at=250)
                db.saveRule(MessageRule(NoticeMatch("chat","WeChat","Lab","sale"),Feedback.MUTE))
                db.accept(ad,ad,true)
                val reply=ad.copy(body="Meeting at 3",at=500)
                db.accept(reply.copy(body="Sale\nMeeting at 3"),reply,true)
                val id=db.createBatch(700)!!
                assertEquals(listOf("Meeting at 3"),db.claimAnalysis(id)!!.map { it.body })
                assertEquals(2,db.notices(id).size)
            }
        } finally { c.deleteDatabase(name) }
    }
    @Test fun feedbackCanBeUndoneAndNeverRestoresExcludedNotifications() {
        val name="test-feedback.db"
        c.deleteDatabase(name)
        val n=Notice(key="1",pkg="wx",app="微信",title="课题组",body="导师：开会",kind="group",at=1500)
        val match=NoticeMatch(n.pkg,n.app,n.title,"导师")
        try {
            Store(c,name,emptySet()).use { db ->
                db.startFocus(20,FocusMode.SINGLE,1000)
                assertTrue(db.insert(n))
                assertTrue(db.insert(n.copy(key="2",title="校友群")))
                assertEquals(1,db.previewSample().count(match::matches))
                val id=db.createBatch(2000)!!
                db.saveRule(MessageRule(match,Feedback.MUTE))
                val left=db.claimAnalysis(id)!!
                assertEquals(listOf("校友群"),left.map { it.title })
                db.saveRule(MessageRule(match,Feedback.KEEP))
                assertEquals(1,db.messageRules().size)
                assertEquals(2,db.notices(id).size)
                db.transition(id,"ANALYZING","FAILED")
                assertTrue(db.retry(id))
                assertEquals(listOf(true,false),db.claimAnalysis(id)!!.map { it.forceKeep })
                db.transition(id,"ANALYZING","FAILED")
                db.addFilter("app",n.pkg,n.app)
                assertTrue(db.retry(id))
                assertTrue(db.claimAnalysis(id)!!.isEmpty())
                assertTrue(db.previewSample().isEmpty())
                assertFalse(db.insert(n.copy(at=2200)))
                db.removeRule(db.messageRules().single().id)
                assertTrue(db.messageRules().isEmpty())
            }
        } finally { c.deleteDatabase(name) }
    }
}
