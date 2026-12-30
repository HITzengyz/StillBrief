package com.focusinbox.app

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.Assume.assumeTrue
import java.io.File
import java.time.LocalDate

class SyncStoreTest {
    @Test fun desktopOwnershipAcrossRoundsAndLocalOverride() {
        val file="desktop.db"
        c.deleteDatabase(file)
        Store(c,file).use { db ->
            val now=System.currentTimeMillis()
            fun cmd(n:Int,state:String)=org.json.JSONObject().put("rev",n.toString().padStart(32,'0'))
                .put("session","x1").put("state",state).put("minutes",1).put("edge",now+40_000)
            assertEquals("applied",db.applyDesktop(cmd(1,"running"),now))
            assertEquals(now+40_000,db.timer().end)
            db.advanceTimer(now=now+42_000)
            assertEquals(1L,db.timer().completedRounds)
            assertEquals("applied",db.applyDesktop(cmd(2,"paused"),now+43_000))
            assertEquals("PAUSED",db.timer().state)
            db.applyDesktop(cmd(3,"running"),now+44_000)
            db.stopFocus(now+45_000)
            db.applyDesktop(cmd(3,"running"),now+46_000)
            assertEquals("IDLE",db.timer().state)
            val manual=db.startFocus(35,FocusMode.SINGLE,now+47_000)
            assertEquals("busy",db.applyDesktop(cmd(4,"running"),now+48_000))
            db.applyDesktop(cmd(5,"stopped"),now+49_000)
            assertEquals(manual,db.timer())
        }
    }

    private val c=InstrumentationRegistry.getInstrumentation().targetContext
    private val k=LocalDate.of(2027,3,12)
    @Test fun downloadRechecksEditAndPreservesActualAndReview() {
        val file="sync-test.db"
        c.deleteDatabase(file)
        Store(c,file).use { db ->
            val start=k.zero()+1000L
            val log=TaskLog("go",start,running=null,end=start+60000L)
            val local=Slot("gym",720,780)
            db.editDay(k) { it.copy(review="private",logs=listOf(log),slots=listOf(local)) }
            val s=Slot("personal",540,600)
            val p=RemotePlan("f".repeat(32),listOf(s),mapOf("personal" to "课题组"))
            assertFalse(db.acceptPlan(k,emptyList(),p))
            assertNull(db.book(k).project(s.project))
            assertTrue(db.acceptPlan(k,listOf(local),p))
            val d=db.book(k).day(k)
            assertEquals("private",d.review)
            assertEquals(listOf(log),d.logs)
            assertEquals(listOf(local),d.baseline)
            assertEquals(p.slots,d.slots)
            assertEquals("课题组",db.book(k).project(s.project)?.name)
        }
        c.deleteDatabase(file)
    }

    @Test fun invalidPairNeverEnablesHttpOrUrlCredentials() {
        for(url in listOf("http://example.com","https://user@example.com","https://example.com?a=1","https://example.com/path")) {
            val profile=org.json.JSONObject().put("url",url).put("token","a".repeat(43)).toString()
            assertThrows(IllegalArgumentException::class.java) { PlanRemote(profile) }
        }
    }
}

// Run only in a disposable QA application with its own fresh loopback service.
class SyncNetworkTest {
    @Test fun encryptedPairBothDirectionsConflictResolutionAndDeletion() {
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val file=File(c.filesDir,"pair-test.json")
        assumeTrue(c.packageName.endsWith(".plannerqa") && file.isFile)
        val profile=file.readText()
        val web=PlanRemote(profile)
        require(web.origin.startsWith("https://127.0.0.1:"))
        val k=LocalDate.of(2027,5,14)
        val slot=Slot("go",540,600,"电脑添加")
        val names=mapOf("go" to "学习")
        val base=web.download()[k]?.rev.orEmpty()
        val tag=web.snapshotTag!!
        assertNull(web.changes(tag))
        assertTrue(web.upload(k,RemotePlan(base,listOf(slot),names)).first)
        c.remotePrefs().edit().clear().putString("origin",web.origin).commit()
        val config=Settings(c)
        config.planProfile=profile
        fun sync() {
            PlanSync.run(c)
            assertNull(c.planPrefs().getString("cloudError",null))
        }
        fun phone()=Store(c).use { it.book(k).day(k).slots }
        try {
            sync()
            assertEquals(listOf(slot),phone())
            val revision=plannerRevision.get()
            sync()
            assertEquals(revision,plannerRevision.get())
            val edit=slot.copy(title="手机修改")
            assertTrue(Store(c).use { it.replacePlan(k,listOf(slot),listOf(edit)) })
            sync()
            val before=web.download().getValue(k)
            assertEquals(listOf(edit),before.slots)
            val theirs=slot.copy(title="电脑修改")
            val mine=slot.copy(title="手机再次修改")
            assertTrue(web.upload(k,RemotePlan(before.rev,listOf(theirs),names)).first)
            assertTrue(Store(c).use { it.replacePlan(k,listOf(edit),listOf(mine)) })
            sync()
            assertEquals(listOf(mine),phone())
            val conflict=c.remotePrefs().getString("conflict/$k",null)!!
            assertTrue(PlanSync.resolve(c,k,listOf(mine),conflict,false))
            sync()
            val chosen=web.download().getValue(k)
            assertEquals(listOf(mine),chosen.slots)
            assertTrue(web.upload(k,RemotePlan(chosen.rev,emptyList(),emptyMap())).first)
            sync()
            assertTrue(phone().isEmpty())
            DesktopLink.refresh(c,visible=true,reset=true)
            var rev=web.focus()!!.getString("rev")
            fun send(state:String,expected:String) {
                val payload=org.json.JSONObject().put("base",rev).put("session","test")
                    .put("state",state).put("minutes",35).put("edge",System.currentTimeMillis()+2_100_000)
                val result=web.publishFocus(payload)
                assertEquals(200,result.first)
                rev=result.second.getString("rev")
                for(i in 1..80) {
                    if(web.focus()!!.optString("ack")=="applied") {
                        assertEquals(expected,Store(c).use { it.timer().state })
                        return
                    }
                    Thread.sleep(100)
                }
                fail("No phone acknowledgement for "+state)
            }
            send("running","RUNNING")
            send("paused","PAUSED")
            send("running","RUNNING")
            send("stopped","IDLE")
            DesktopLink.refresh(c,visible=false,reset=true)
        } finally { config.planProfile=""; file.delete() }
    }
}
