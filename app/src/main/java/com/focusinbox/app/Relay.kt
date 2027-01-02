package com.focusinbox.app

import android.content.Context
import androidx.work.*
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.atomic.AtomicLong

// Use the same SQLite transaction as the timer. A widget tap, an alarm and
// an activity click all leave exactly the same durable command behind.
private const val CURRENT = "relay/current"
private const val OUTBOX = "relay/outbox"
internal val relayEpoch = AtomicLong()
private fun Store.outgoing() = value(OUTBOX)?.let(::JSONArray) ?: JSONArray()
internal fun Store.relayCurrent() = value(CURRENT)?.let(::JSONObject)
internal fun Store.relayPending(): JSONObject? = outgoing().optJSONObject(0)
internal fun Store.resetRelay() {
    set(CURRENT,null)
    set(OUTBOX,null)
    set("desktopSession",null)
    set("desktopRev",null)
    relayEpoch.incrementAndGet()
}

internal fun Store.publishTimer(before: Store.Timer, next: Store.Timer, at: Long): Boolean {
    val start = before.state=="IDLE" && next.state!="IDLE"
    val previous=relayCurrent()
    if(!start && previous==null) return false
    // Advancing to another round is deterministic on every device.
    if(!start && before.state==next.state && before.mode==next.mode &&
        before.stopAt==next.stopAt && before.maxRounds==next.maxRounds &&
        (before.roundId!=next.roundId || before.end==next.end && before.remaining==next.remaining)) return false

    val clock=previous?.getJSONObject("clock") ?: JSONObject().apply {
        val b=book(dayOf(at))
        val task=b.current?.takeIf { taskOwned() }
        val slot=b.day(dayOf(at)).slots.firstOrNull { it.contains(((at-dayOf(at).zero())/60000).toInt()) &&
            (task==null || it.project==task.project) }
        put("project",task?.project ?: slot?.project ?: "thesis")
        put("slot",slot?.id.orEmpty())
        put("spans",JSONArray())
    }
    val session=if(start) value("taskOwner") ?: newId() else previous!!.getString("session")
    val prior=clock.optLong("since")
    if(prior>0L && at>prior) clock.getJSONArray("spans").put(JSONArray().put(prior).put(at))
    val state=if(next.state=="IDLE") "stopped" else if(next.state=="PAUSED") "paused" else "running"
    val left=when(state) {
        "running" -> next.end-at
        "paused" -> next.remaining+next.clipped
        else -> 1L
    }.coerceIn(1L,10_800_000L)
    clock.put("since",if(state=="running") at else 0L)
        .put("left",left).put("mode",next.mode.name).put("deadline",next.stopAt)
        .put("rounds",when {
            next.mode==FocusMode.SINGLE -> 1L
            next.maxRounds>0 -> (next.maxRounds-next.completedRounds).coerceAtLeast(1)
            else -> 0L
        })
    val cmd=JSONObject().put("state",state).put("minutes",next.interval/60000)
        .put("session",session).put("edge",if(state=="running") at+left else 0L)
        .put("clock",clock).put("base",previous?.optString("base").orEmpty())
    set(CURRENT,if(state=="stopped") null else cmd.toString())
    val queue=outgoing()
    val tail=queue.length()-1
    if(tail>=0 && queue.getJSONObject(tail).getString("session")==session) queue.remove(tail)
    set(OUTBOX,queue.put(cmd).toString())
    relayEpoch.incrementAndGet()
    return true
}

// Only advance a newer local operation on the reply to our own write. A 409
// means a peer has already acted, so fetch that state instead of overwriting it.
internal fun Store.acceptRelayReply(cmd: JSONObject, status: Int, remote: JSONObject) = transaction {
    val queue=outgoing()
    val head=queue.optJSONObject(0) ?: return@transaction
    val id=cmd.getString("session")
    if(head.getString("session")!=id) return@transaction
    if(status==409 || head.toString()==cmd.toString()) queue.remove(0)
    else head.put("base",remote.getString("rev"))
    set(OUTBOX,if(queue.length()==0) null else queue.toString())
    if(status==200) {
        relayCurrent()?.takeIf { it.optString("session")==id }?.let {
            set(CURRENT,it.put("base",remote.getString("rev")).toString())
        }
        set("desktopRev",remote.getString("rev"))
        set("desktopAck","applied")
        if(cmd.optString("state")=="stopped") importIntervals(remote)
    } else {
        set("desktopRev",null)
        if(remote.optString("session")!=id && relayCurrent()?.optString("session")==id) {
            set(CURRENT,null) // Keep the conflicting independent timer local.
        }
    }
    relayEpoch.incrementAndGet()
}

private fun JSONObject.intervals():List<Stretch> {
    val a=getJSONArray("spans")
    require(a.length()<=1025)
    var previous=0L
    var total=0L
    return List(a.length()) { i ->
        val part=a.getJSONArray(i)
        val start=part.getLong(0)
        val end=part.getLong(1)
        require(start>=previous && end>start && end<10_000_000_000_000L)
        total+=end-start
        require(total<=366L*86400000L)
        previous=end
        Stretch(start,end)
    }
}

// Preserve manually edited days. Existing task-owned records are already in
// the ledger. Free focus sessions are imported once, split at the local midnight.
private fun Store.importIntervals(f:JSONObject) {
    val session=f.getString("session")
    require(session.matches(Regex("[A-Za-z0-9_-]{1,64}")) && f.getString("state")=="stopped")
    val seen="relaySeen/$session"
    if(value(seen)!=null) return
    val c=f.getJSONObject("clock")
    val spans=c.intervals()
    if(spans.isEmpty()) return
    val first=dayOf(spans.first().start)
    val book=book(first)
    if(book.day(first).logs.none { it.id==session }) {
        val project=book.project(c.optString("project")) ?: book.projects.firstOrNull { !it.hidden } ?: return
        val label=book.day(first).slots.find { it.id==c.optString("slot") }?.title.orEmpty()
        val days=linkedMapOf<java.time.LocalDate,MutableList<Stretch>>()
        for(span in spans) {
            var at=span.start
            while(at<span.end) {
                val day=dayOf(at)
                val until=minOf(day.plusDays(1).zero(),span.end)
                days.getOrPut(day) { mutableListOf() }.add(Stretch(at,until))
                at=until
            }
        }
        for((day,parts) in days) {
            val b=book(day)
            val d=b.day(day)
            if(d.logs.size>=80) continue
            val busy=b.days.values.flatMap { it.logs }.flatMap { it.stretches(Long.MAX_VALUE) }
            val free=parts.flatMap { span ->
                busy.fold(listOf(span)) { left,block ->
                    left.flatMap { x ->
                        if(block.end<=x.start || block.start>=x.end) listOf(x)
                        else listOf(Stretch(x.start,block.start),Stretch(block.end,x.end)).filter { it.start<it.end }
                    }
                }
            }
            if(free.isEmpty()) continue
            val log=TaskLog(project.id,free.first().start,running=null,end=free.last().end,
                seconds=free.sumOf { it.end-it.start }/1000,parts=free,label=label)
            putDay(day,d.freeze().copy(logs=(d.logs+log).sortedBy { it.start }))
        }
    }
    set(seen,spans.last().end.toString())
}

// A stopped session can reach the phone long after the other device stopped.
// Close the pending notification window and the owned task at the shared
// boundary. Reconcile only the live task, never a record edited afterwards.
private fun Store.finishRemote(f:JSONObject,now:Long) {
    val t=timer()
    val session=f.getString("session")
    if(relayCurrent()?.optString("session")!=session) return
    val spans=f.getJSONObject("clock").intervals()
    val last=spans.lastOrNull()?.end
    val closed=f.optLong("closedAt").takeIf { it>0 } ?: last ?: now
    val at=closed.coerceAtMost(now).coerceAtLeast(t.start)
    val owner=if(taskOwned()) book(dayOf(t.start)).current?.takeIf { it.id==session } else null
    if(at<now) writableDatabase.execSQL("DELETE FROM notices WHERE roundId=? AND batch IS NULL AND at>=?",arrayOf(t.roundId,at))
    stopFocus(at)
    if(owner!=null && last!=null && spans.first().start==owner.start && last<=at) {
        val day=dayOf(owner.start)
        val d=book(day).day(day)
        putDay(day,d.copy(logs=d.logs.map {
            if(it.id!=session) it else it.copy(parts=spans,seconds=spans.sumOf { part -> part.end-part.start }/1000,
                end=at,running=null)
        }))
    }
    set(CURRENT,null)
}

internal fun Store.applyRelay(data: JSONObject, now: Long=System.currentTimeMillis()):String = transaction {
    if(relayPending()!=null) return@transaction "pending"
    val f=data.getJSONObject("focus")
    val revision=f.getString("rev")
    val history=data.getJSONArray("history")
    val current=relayCurrent()?.optString("session")
    receivingRelay=true
    try {
        for(i in history.length()-1 downTo 0) {
            val record=history.getJSONObject(i)
            if(record.getString("session")==current) finishRemote(record,now)
            importIntervals(record)
        }
        if(revision.isEmpty()) return@transaction "applied"
        if(!f.has("clock")) return@transaction applyDesktop(f,now)
        if(value("desktopRev")==revision) return@transaction value("desktopAck") ?: "applied"
        val session=f.getString("session")
        val state=f.getString("state")
        val minutes=f.getInt("minutes")
        val c=f.getJSONObject("clock")
        val mode=FocusMode.valueOf(c.getString("mode"))
        val since=c.getLong("since")
        val deadline=c.getLong("deadline")
        val rounds=c.getLong("rounds")
        val left=c.getLong("left")
        val edge=f.getLong("edge")
        val interval=minutes*60000L
        require(session.matches(Regex("[A-Za-z0-9_-]{1,64}")) && minutes in 1..180 &&
            state in setOf("running","paused","stopped") && left in 1..10_800_000L &&
            deadline in 0 until 10_000_000_000_000L && rounds in 0L..999L &&
            since in 0 until 10_000_000_000_000L && (state=="running")== (since>0) &&
            edge==if(since==0L) 0L else since+left)
        val skipped=if(since>0 && edge<=now) 1+(now-edge)/interval else 0L
        val stopped=state=="stopped" || deadline in 1..now || rounds>0 && skipped>=rounds
        val ack=when {
            stopped -> {
                if(state=="stopped") {
                    finishRemote(f,now)
                    importIntervals(f)
                } else if(current==session) {
                    stopFocus(now)
                    set(CURRENT,null)
                }
                "applied"
            }
            timer().state!="IDLE" && relayCurrent()?.optString("session")!=session -> "busy"
            else -> {
                val active=timer()
                val spans=c.intervals()
                if(active.state=="IDLE") startFocus(minutes,mode,now)
                if(active.state=="PAUSED" && state=="running")
                    startFocus(minutes,mode,since.coerceAtMost(now).coerceAtLeast(active.start))
                if(state=="paused" && timer().state=="RUNNING")
                    pauseFocus((spans.lastOrNull()?.end ?: now).coerceAtMost(now).coerceAtLeast(timer().start))
                val slot=book(dayOf(now)).day(dayOf(now)).slots.firstOrNull { it.id==c.optString("slot") }
                if(slot!=null) set("currentNote",workKey(slot.project,slot.title))
                alignRelayTimer(interval,mode,if(since>0) edge+skipped*interval-now else left,
                    deadline,if(rounds>0) rounds-skipped else 0,now)
                set(CURRENT,JSONObject(f.toString()).apply {
                    remove("rev"); remove("ack"); put("base",revision)
                }.toString())
                "applied"
            }
        }
        set("desktopRev",revision)
        set("desktopAck",ack)
        ack
    } finally { receivingRelay=false }
}

internal fun pushRelay(context:Context,keep:Boolean=false) {
    val policy=if(keep) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.APPEND_OR_REPLACE
    WorkManager.getInstance(context).enqueueUniqueWork("focus-relay",policy,
        OneTimeWorkRequestBuilder<RelayWorker>().setConstraints(Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
}

class RelayWorker(c: Context,p: WorkerParameters):Worker(c,p) {
    override fun doWork():Result {
        val c=applicationContext
        try {
            val profile=readCredential { Settings(c).planProfile } ?: return Result.success()
            if(profile.isBlank()) return Result.success()
            val api=PlanRemote(profile)
            while(!isStopped && Settings(c).paired && DesktopLink.enabled(c)) {
                val cmd=Store(c).use { it.relayPending() } ?: break
                val (status,remote)=api.publishFocus(cmd)
                if(Settings(c).planProfile!=profile) return Result.success()
                Store(c).use { it.acceptRelayReply(cmd,status,remote) }
                if(status==409) {
                    val snapshot=api.relay(null).second ?: return Result.retry()
                    if(Settings(c).planProfile==profile && DesktopLink.enabled(c)) TimerEngine.relay(c,snapshot)
                }
            }
            return Result.success()
        } catch(_:InvalidPair) { return Result.failure() }
          catch(_:UpdateSyncServer) { return Result.failure() }
          catch(_:IOException) { return Result.retry() }
          catch(_:GeneralSecurityException) { return Result.failure() }
          catch(_:JSONException) { return Result.failure() }
          catch(_:IllegalArgumentException) { return Result.failure() }
    }
}
