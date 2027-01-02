package com.focusinbox.app

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class RelayTest {
    private val c=InstrumentationRegistry.getInstrumentation().targetContext
    private val at=dayOf().zero()+60000L*600
    private fun state(f:JSONObject,history:JSONArray=JSONArray())=
        JSONObject().put("focus",f).put("history",history)
    private fun change(cmd:JSONObject,rev:String) = JSONObject(cmd.toString()).apply {
        remove("base"); put("rev",rev);put("ack","")
    }
    private fun runTest(test:(Store)->Unit) {
        val file="relay-test.db"
        c.deleteDatabase(file)
        Store(c,file).use(test)
    }
    @Test fun localStartRemotePauseLocalResumeAndFinalReplay()=runTest { db ->
        val old=db.timer()
        val timer=db.startFocus(35,FocusMode.LOOP,at)
        db.publishTimer(old,timer,at)
        val start=db.relayPending()!!
        val first=change(start,"1")
        assertEquals("pending",db.applyRelay(state(first),at))
        db.acceptRelayReply(start,200,first)
        assertEquals("applied",db.applyRelay(state(first),at+1000))
        assertEquals(timer,db.timer())
        val pause=change(first,"2").put("state","paused").put("edge",0)
        pause.getJSONObject("clock").put("since",0).put("left",2_040_000)
            .put("spans",JSONArray().put(JSONArray().put(at).put(at+60000)))
        assertEquals("applied",db.applyRelay(state(pause),at+61000))
        val paused=db.timer()
        assertEquals("PAUSED",paused.state)
        assertEquals(2040000L,paused.remaining)
        assertNull(db.relayPending())
        val resumed=db.startFocus(35,FocusMode.LOOP,at+120000)
        db.publishTimer(paused,resumed,at+120000)
        val command=db.relayPending()!!
        assertEquals("2",command.getString("base"))
        assertEquals(at+2160000,command.getLong("edge"))
        db.acceptRelayReply(command,200,change(command,"3"))
        val stop=change(command,"4").put("state","stopped").put("edge",0)
        stop.getJSONObject("clock").put("since",0).getJSONArray("spans")
            .put(JSONArray().put(at+120000).put(at+180000))
        val snapshot=state(stop,JSONArray().put(stop))
        repeat(3) { db.applyRelay(snapshot,at+181000+it) }
        assertEquals("IDLE",db.timer().state)
        val single=db.book().day(dayOf(at)).logs.single()
        assertEquals(120L,single.seconds)
        assertEquals(2,single.parts.size)
        assertTrue(db.saveRecord(dayOf(at),null,single,at+200000))
        db.applyRelay(snapshot,at+201000)
        assertTrue(db.book().day(dayOf(at)).logs.isEmpty())
        assertNull(db.relayPending())
    }
    @Test fun singleBoundAndStaleReply()=runTest { db ->
        val old=db.timer()
        val t=db.startFocus(15,FocusMode.SINGLE,at)
        db.publishTimer(old,t,at)
        val start=db.relayPending()!!
        val paused=db.pauseFocus(at+35000)
        db.publishTimer(t,paused,at+35000)
        db.acceptRelayReply(start,200,change(start,"17"))
        val p=db.relayPending()!!
        assertEquals("paused",p.getString("state"))
        assertEquals("17",p.getString("base"))
        assertEquals(1,p.getJSONObject("clock").getInt("rounds"))
        db.acceptRelayReply(p,200,change(p,"18"))
        db.stopFocus(at+36000)
        db.resetRelay()
        db.applyRelay(state(change(start,"19")),at+40000)
        assertEquals(at+900000,db.timer().end)
        assertEquals(FocusMode.SINGLE,db.timer().mode)
        db.advanceTimer(now=at+900005)
        assertEquals("IDLE",db.timer().state)
    }
    @Test fun ownedTaskIsNotCountedTwice()=runTest { db ->
        db.followTasks(true)
        val old=db.timer()
        assertTrue(db.taskCommand(TaskAction.START,"go",null,25,at))
        val active=db.timer()
        db.publishTimer(old,active,at)
        val id=db.book().current!!.id
        assertEquals(id,db.relayPending()!!.getString("session"))
        db.stopFocus(at+60000)
        db.publishTimer(active,db.timer(),at+60000)
        val cmd=db.relayPending()!!
        val done=change(cmd,"14")
        db.acceptRelayReply(cmd,200,done)
        db.applyRelay(state(done,JSONArray().put(done)),at+70000)
        assertEquals(60L,db.book().day(dayOf(at)).logs.single().seconds)
    }
    @Test fun delayedStopReconcilesOwnedTimeAndClosesPendingMessagesAtTheRealStop()=runTest { db ->
        db.followTasks(true)
        val old=db.timer()
        assertTrue(db.taskCommand(TaskAction.START,"go",null,25,at,label="Read"))
        db.publishTimer(old,db.timer(),at)
        val start=db.relayPending()!!
        db.acceptRelayReply(start,200,change(start,"1"))
        fun message(text:String,ms:Long)=Notice(0,text,"chat","Chat","Friend",text,at+ms,kind="private",sourceTime=at+ms)
        assertTrue(db.insert(message("before",10000)))
        assertTrue(db.insert(message("after",200000)))
        val closed=change(start,"4").put("state","stopped").put("edge",0)
        closed.getJSONObject("clock").put("since",0).getJSONArray("spans")
            .put(JSONArray().put(at).put(at+60000)).put(JSONArray().put(at+120000).put(at+180000))
        val packet=state(closed,JSONArray().put(closed))
        repeat(2) { db.applyRelay(packet,at+240000+it) }
        val log=db.book(dayOf(at)).day(dayOf(at)).logs.single()
        assertEquals(120L,log.seconds)
        assertEquals("Read",log.label)
        assertEquals(at+180000,log.end)
        assertEquals(2,log.parts.size)
        assertEquals("before",db.notices(db.batches().single().id).single().body)
    }
    @Test fun discardedTaskStaysDiscardedOnHistoryReplay()=runTest { db ->
        db.followTasks(true)
        val old=db.timer()
        db.taskCommand(TaskAction.START,"go",null,25,at)
        val running=db.timer()
        db.publishTimer(old,running,at)
        val start=db.relayPending()!!
        assertTrue(db.taskCommand(TaskAction.DISCARD,"go",start.getString("session"),25,at+60000))
        db.publishTimer(running,db.timer(),at+60000)
        val cmd=db.relayPending()!!
        val done=change(cmd,"15")
        db.acceptRelayReply(cmd,200,done)
        db.applyRelay(state(done,JSONArray().put(done)),at+70000)
        assertTrue(db.book(dayOf(at)).day(dayOf(at)).logs.isEmpty())
    }
    @Test fun noKeysNoRawNotificationsNoCodes() {
        val b=Batch(1,"SENDING",at,"下午三点组会","","11")
        val msg=Notice(11,"k","any","微信","老师","内部资料",at)
        val payload=DesktopBrief.payload(b,listOf(msg),"random",at+1)!!
        assertEquals(setOf("id","at","text"),payload.keys().asSequence().toSet())
        assertFalse(payload.toString().contains("内部资料"))
        assertNull(DesktopBrief.payload(b,emptyList(),"random",at))
        assertNull(DesktopBrief.payload(b.copy(instantKey="k"),listOf(msg),"random",at))
        assertNull(DesktopBrief.payload(b.copy(watchNow=true),listOf(msg),"random",at))
        assertNull(DesktopBrief.payload(b.copy(message="验证码 123456"),listOf(msg),"random",at))
        assertNull(DesktopBrief.payload(b,listOf(msg.copy(title="验证码 568042")),"random",at))
        assertNull(DesktopBrief.payload(b,listOf(msg),"random",at+86400000))
    }
}
