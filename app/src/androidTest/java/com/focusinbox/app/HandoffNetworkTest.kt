package com.focusinbox.app

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Pair only the disposable QA app with a fresh loopback server. The companion
 * Rust test supplies the other half, including the desktop clock and inbox. */
class HandoffNetworkTest {
    @Test fun phoneToDesktop() {
        val test=InstrumentationRegistry.getArguments()
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val file=File(c.filesDir,"handoff-test.json")
        assumeTrue(test.getString("handoff")=="1" && c.packageName.endsWith(".plannerqa") && file.isFile)
        val profile=file.readText()
        val api=PlanRemote(profile)
        require(api.origin.startsWith("https://127.0.0.1:"))
        val settings=Settings(c)
        require(!settings.paired)
        fun awaitState(label:String,check:()->Boolean) {
            repeat(240) { if(check()) return; Thread.sleep(125) }
            fail("Timeout: $label")
        }
        val now=System.currentTimeMillis()
        val day=dayOf(now).plusDays(1)
        var proposal=""
        try {
            settings.enabled=true
            settings.focusMode=FocusMode.SINGLE
            c.planPrefs().edit().putBoolean("desktopLink",true).commit()
            assertTrue(PlanSync.join(c,profile,api.origin))
            DesktopBrief.enable(c,true)
            DesktopLink.refresh(c,visible=true)
            TimerEngine.start(c,15)
            awaitState("desktop pause") { Store(c).use { it.timer().state=="PAUSED" } }
            val paused=Store(c).use { it.timer() }
            assertTrue(paused.remaining in 1 until 900000L)
            Thread.sleep(1100)
            TimerEngine.start(c)
            Store(c).use { db ->
                assertEquals("RUNNING",db.timer().state)
                assertTrue(db.collect(Notice(key="demo",pkg="org.example.test",app="聊天",title="张老师",
                    body="明天下午三点组会，准备实验结果。",at=now,kind="private")))
                val id=db.createBatch()!!
                val items=db.claimAnalysis(id)!!
                val source=items.single().id
                val selected=Policy.parse("""{"selected_ids":[$source],"message":"张老师提醒明天 15:00 组会，准备实验结果。",
                    "suggestions":[{"source":$source,"title":"组会","date":"$day","start":"15:00","end":""},
                    {"source":$source,"title":"准备实验结果","date":"","start":"","end":""}]}""",items)
                assertTrue(db.saveAnalysis(id,"ANALYZING",selected))
                proposal=db.suggestions(id).first().id
                val b=db.get(id)!!
                assertTrue(db.claimDelivery(b,false))
                DesktopBrief.enqueue(c,b)
                assertTrue(db.transition(id,"SENDING","DONE"))
            }
            awaitState("desktop stop") { Store(c).use { it.timer().state=="IDLE" } }
            PlanSync.run(c)
            Store(c).use { db ->
                assertEquals(day,db.scheduled(proposal))
                val slot=db.book(day).day(day).slots.single { it.id==proposal }
                assertEquals("组会 · 线上",slot.title)
                assertEquals(900,slot.from)
                assertFalse(db.scheduleIdea(day.plusDays(1),slot))
                assertTrue(db.replacePlan(day,listOf(slot),emptyList()))
            }
            awaitState("history") { Store(c).use { it.book().day(dayOf(now)).logs.any { log-> log.start>=now }} }
            val result=Store(c).use { it.book().day(dayOf(now)).logs.single { log->log.start>=now } }
            val spans=api.relay(null).second!!.getJSONArray("history").getJSONObject(0).getJSONObject("clock").getJSONArray("spans")
            assertEquals(2,spans.length())
            assertEquals(List(2) { i->Stretch(spans.getJSONArray(i).getLong(0),spans.getJSONArray(i).getLong(1)) },result.parts)
        } finally {
            DesktopLink.refresh(c,visible=false)
            settings.enabled=false
            PlanSync.pair(c,"","")
            TimerEngine.rest(c)
        }
    }
}
