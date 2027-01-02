package com.focusinbox.app

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.SystemClock
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import kotlin.concurrent.thread

// Ownership survives automatic round changes. Returning to IDLE clears it, including
// when the user ends a session from a widget, so a delayed stop cannot end a new timer.
internal fun Store.applyDesktop(cmd:JSONObject,now:Long=System.currentTimeMillis()):String = transaction {
    val rev=cmd.getString("rev")
    require(rev.matches(Regex("(expired_)?[0-9a-f]{32}")))
    if(value("desktopRev")==rev) return@transaction value("desktopAck") ?: "busy"
    val session=cmd.getString("session")
    val state=cmd.getString("state")
    val minutes=cmd.getInt("minutes")
    val edge=cmd.getLong("edge")
    require(session.matches(Regex("[A-Za-z0-9_-]{1,64}")) && minutes in 1..180 && edge in 0..9_999_999_999_999L)
    require(state in setOf("running","paused","stopped"))
    val owner=value("desktopSession")
    val ack=when {
        state=="stopped" -> {
            if(owner==session) stopFocus(now)
            "applied"
        }
        timer().state!="IDLE" && owner==null -> "busy"
        state=="paused" -> {
            if(owner==session) pauseFocus(now)
            if(owner==session) "applied" else "busy"
        }
        else -> {
            if(owner!=null && owner!=session) stopFocus(now)
            startFocus(minutes,FocusMode.LOOP,now)
            alignDesktopTimer(edge,now)
            set("desktopSession",session)
            "applied"
        }
    }
    set("desktopRev",rev); set("desktopAck",ack)
    ack
}

internal object DesktopLink {
    private var foreground=false
    @Volatile private var worker:Thread?=null
    fun enabled(c:Context)=c.planPrefs().getBoolean("desktopLink",true)

    @Synchronized fun refresh(context:Context,visible:Boolean?=null,reset:Boolean=false) {
        val c=context.applicationContext
        if(visible!=null) foreground=visible
        val paired=Settings(c).paired
        val listen=paired && enabled(c) && (foreground || InboxListener.connected)
        if(reset || !listen) {
            worker?.interrupt()
            worker=null
        }
        if(reset) Store(c).use { db -> db.transaction { db.resetRelay() } }
        if(!listen || worker?.isAlive==true) return
        worker=thread(start=false,isDaemon=true,name="focus-link") { listenForCommands(c) }.also { it.start() }
    }

    private fun listenForCommands(c:Context) {
        val self=Thread.currentThread()
        var backoff=5_000L
        while(worker===self && !self.isInterrupted) {
            try {
                val profile=readCredential { Settings(c).planProfile } ?: return
                if(profile.isEmpty()) return
                val remote=PlanRemote(profile)
                var revision:String?=null
                var tag:String?=null
                var retryModernAt=0L
                if(Store(c).use { it.relayPending()!=null }) pushRelay(c,keep=true)
                while(worker===self && !self.isInterrupted) {
                    val epoch=relayEpoch.get()
                    val snapshot=if(SystemClock.elapsedRealtime()<retryModernAt) {
                        val f=remote.focus(revision) ?: continue
                        JSONObject().put("focus",f).put("history",org.json.JSONArray())
                    } else {
                        val result=try { remote.relay(tag) } catch(_:UpdateSyncServer) {
                            retryModernAt=SystemClock.elapsedRealtime()+120_000
                            synchronized(this) {
                                if(worker!==self) return
                                if(!c.planPrefs().getBoolean("oldServer",false)) {
                                    Store(c).use { db -> db.transaction { db.resetRelay() } }
                                    c.planPrefs().edit().putBoolean("oldServer",true).apply()
                                    PlanSync.revision.incrementAndGet()
                                }
                            }
                            continue
                        }
                        tag=result.first
                        if(worker!==self) return
                        if(c.planPrefs().getBoolean("oldServer",false)) {
                            c.planPrefs().edit().remove("oldServer").apply()
                            PlanSync.revision.incrementAndGet()
                        }
                        result.second ?: continue
                    }
                    backoff=5_000L
                    val cmd=snapshot.getJSONObject("focus")
                    revision=cmd.getString("rev")
                    val ack=synchronized(this) {
                        if(worker!==self || !Settings(c).paired || !enabled(c)) return
                        if(epoch!=relayEpoch.get()) "pending" else TimerEngine.relay(c,snapshot)
                    }
                    if(ack=="pending") {
                        tag=null
                        revision=null
                        // WorkManager owns retries while offline. Avoid polling the
                        // server while there is still a local change to send.
                        var delay=250L
                        while(worker===self && Store(c).use { it.relayPending()!=null }) {
                            Thread.sleep(delay)
                            delay=minOf(delay*2,5_000L)
                        }
                        continue
                    }
                    if(revision.isNotEmpty() && cmd.optString("ack")!=ack)
                        remote.publishFocus(JSONObject().put("base",revision).put("ack",ack))
                }
            } catch(_:InterruptedException) { return }
              catch(_:InvalidPair) { return }
              catch(_:IOException) { /* Transient network failure, reconnect below. */ }
              catch(_:SQLiteException) { /* Storage may be temporarily unavailable. */ }
              catch(_:GeneralSecurityException) { return }
              catch(_:JSONException) { return }
              catch(_:IllegalArgumentException) { return }
            if(worker!==self) return
            try { Thread.sleep(backoff) } catch(_:InterruptedException) { return }
            backoff=minOf(120_000L,backoff*2)
        }
    }
}
