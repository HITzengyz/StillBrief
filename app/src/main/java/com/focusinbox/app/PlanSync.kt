package com.focusinbox.app

import android.content.Context
import android.content.OperationApplicationException
import android.content.SharedPreferences
import android.database.sqlite.SQLiteException
import android.os.RemoteException
import androidx.work.*
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

internal fun Context.planPrefs()=getSharedPreferences("plan-sync",Context.MODE_PRIVATE)
internal fun Context.remotePrefs()=getSharedPreferences("plan-versions",Context.MODE_PRIVATE)

internal fun SharedPreferences.target()=getString("calendar",null)?.let {
    val obj=JSONObject(it)
    CalendarTarget(obj.getLong("id"),obj.getString("name"),obj.getString("account"),obj.getString("type"))
}

internal enum class PlanChange { SAME, PULL, PUSH, CONFLICT }

// Keep the last agreed schedule, not a phone timestamp. Two devices may disagree about the time.
internal fun comparePlans(phone:List<Slot>,base:RemotePlan?,server:RemotePlan?):PlanChange=when {
    phone==server?.slots.orEmpty() -> PlanChange.SAME
    server==null -> PlanChange.PUSH
    base==null && server.slots.isEmpty() -> PlanChange.CONFLICT
    phone==base?.slots.orEmpty() -> PlanChange.PULL
    server.rev==base?.rev -> PlanChange.PUSH
    else -> PlanChange.CONFLICT
}

internal fun Store.acceptPlan(k:LocalDate,expected:List<Slot>,remote:RemotePlan):Boolean=transaction {
    val b=book(k)
    if(b.day(k).slots!=expected) return@transaction false
    val additions=remote.names.filterKeys { b.project(it)==null }.map { (id,name) ->
        Project(id,name,"work",0,"min",0,0)
    }
    if(additions.isNotEmpty()) {
        val all=b.projects+additions
        require(all.size<=30 && all.filterNot { it.hidden }.map { it.name }.distinct().size==all.count { !it.hidden })
        set("plan/goals",TimeBookJson.goals(all,newId()).toString())
    }
    check(replacePlan(k,expected,remote.slots))
    remote.slots.filter { it.id.startsWith("msg-") }.forEach { set("idea/"+it.id,null) }
    true
}

internal object PlanSync {
    val revision=AtomicLong()
    private const val PERIODIC="periodic-plans"
    private fun enabled(c:Context)=c.planPrefs().contains("calendar") || Settings(c).paired
    fun push(c:Context) {
        if(enabled(c)) WorkManager.getInstance(c).enqueueUniqueWork(
            "sync-plans",ExistingWorkPolicy.APPEND_OR_REPLACE,OneTimeWorkRequestBuilder<PlanWorker>().build())
    }
    fun schedule(c:Context) {
        revision.incrementAndGet()
        val manager=WorkManager.getInstance(c)
        if(!enabled(c)) { manager.cancelUniqueWork(PERIODIC); return }
        manager.enqueueUniquePeriodicWork(PERIODIC,ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PlanWorker>(15,TimeUnit.MINUTES).setInitialDelay(15,TimeUnit.MINUTES).build())
        push(c)
    }

    @Synchronized fun join(c:Context,profile:String,origin:String):Boolean {
        if(Settings(c).paired) return false
        pair(c,profile,origin)
        return true
    }
    @Synchronized fun pair(c:Context,profile:String,origin:String) {
        val versions=c.remotePrefs()
        if(versions.getString("origin",null)!=origin && !versions.edit().clear().putString("origin",origin).commit()) throw IOException()
        DesktopBrief.enable(c,false)
        c.planPrefs().edit().remove("oldServer").apply()
        Settings(c).planProfile=profile
        DesktopLink.refresh(c,reset=true)
        c.planPrefs().edit().remove("cloudTime").remove("cloudError").apply()
        schedule(c)
    }
    @Synchronized fun calendar(c:Context,target:CalendarTarget?) {
        val row=target?.let { JSONObject().put("id",it.id).put("name",it.name)
            .put("account",it.account).put("type",it.type).toString() }
        c.planPrefs().edit().putString("calendar",row).remove("calendarTime").remove("calendarError").apply()
        schedule(c)
    }
    private fun exchange(c:Context,api:PlanRemote,active:()->Boolean) {
        val versions=c.remotePrefs()
        require(versions.getString("origin",null)==api.origin)
        val book=Store(c).use { it.book(null) }
        val bases=versions.all.filterKeys { it.startsWith("base/") }.map { (key,value) ->
            LocalDate.parse(key.substringAfter("/")) to RemotePlan.parse(JSONObject(value as String))
        }.toMap()
        val dirty=(bases.keys+book.days.keys).any { book.days[it]?.slots.orEmpty()!=bases[it]?.slots.orEmpty() }
        val server=api.changes(if(dirty) null else versions.getString("etag",null)) ?: return
        // Persist the tag only after processing every day. A failed upload must still retry.
        versions.edit().remove("etag").apply()
        val names=book.projects.associate { it.id to it.name }
        var changed=false
        try {
            for(k in server.keys+book.days.keys+bases.keys) {
                if(!active()) return
                val base=bases[k]
                val phone=book.days[k]?.slots.orEmpty()
                val other=server[k]
                var accepted=other
                var conflict=false
                when(comparePlans(phone,base,other)) {
                    PlanChange.SAME -> if(other?.rev==base?.rev && !versions.contains("conflict/$k")) continue
                    PlanChange.PULL -> {
                        if(!Store(c).use { it.acceptPlan(k,phone,other!!) }) return
                        changed=true
                    }
                    PlanChange.PUSH -> {
                        val (ok,result)=api.upload(k,RemotePlan(other?.rev.orEmpty(),phone,names))
                        conflict=!ok
                        accepted=result
                    }
                    PlanChange.CONFLICT -> conflict=true
                }
                val edit=versions.edit()
                if(conflict) edit.putString("conflict/$k",accepted!!.json().toString())
                else edit.remove("conflict/$k").putString("base/$k",accepted?.json()?.toString())
                edit.apply()
            }
            versions.edit().putString("etag",api.snapshotTag).apply()
        } finally { if(changed) TimerEngine.agendaChanged(c) }
    }

    @Synchronized fun resolve(c:Context,k:LocalDate,expected:List<Slot>,raw:String,useServer:Boolean):Boolean {
        val versions=c.remotePrefs()
        if(!Settings(c).paired || versions.getString("conflict/$k",null)!=raw) return false
        val remote=RemotePlan.parse(JSONObject(raw))
        val ok=Store(c).use { if(useServer) it.acceptPlan(k,expected,remote) else it.book(k).day(k).slots==expected }
        if(ok) {
            versions.edit().putString("base/$k",raw).remove("conflict/$k").apply()
            if(useServer) TimerEngine.agendaChanged(c)
            revision.incrementAndGet()
            push(c)
        }
        return ok
    }

    @Synchronized fun run(c:Context,active:()->Boolean={true}) {
        val prefs=c.planPrefs()
        val settings=Settings(c)
        if(!enabled(c)) { schedule(c); return }
        fun report(key:String,error:String?=null) {
            prefs.edit().putString(key+"Error",error).apply {
                if(error==null) putLong(key+"Time",System.currentTimeMillis())
            }.apply()
            revision.incrementAndGet()
        }
        if(settings.paired) {
            try {
                val profile=readCredential { settings.planProfile } ?: throw InvalidPair()
                exchange(c,PlanRemote(profile)) { settings.paired && active() }
                if(active() && settings.paired) report("cloud")
            } catch(_:InvalidPair) { report("cloud","auth") }
              catch(_:IOException) { report("cloud","network") }
              catch(_:GeneralSecurityException) { report("cloud","auth") }
              catch(_:JSONException) { report("cloud","data") }
              catch(_:DateTimeParseException) { report("cloud","data") }
              catch(_:IllegalArgumentException) { report("cloud","data") }
              catch(_:SQLiteException) { report("cloud","storage") }
        }
        val destination=prefs.target() ?: return
        if(!active()) return
        val error=calendarOperation {
            val book=Store(c).use { it.book(null) }
            val ui=LocaleHelper.wrap(c)
            PlanCalendar(c).publish(destination,book.planEvents { it.title(ui) })
            true
        }
        report("calendar",if(error==null) "calendar" else null)
    }
}

internal fun <T> calendarOperation(block:()->T):T?=try { block() }
    catch(_:SecurityException) { null }
    catch(_:IOException) { null }
    catch(_:SQLiteException) { null }
    catch(_:IllegalArgumentException) { null }
    catch(_:OperationApplicationException) { null }
    catch(_:RemoteException) { null }
    catch(_:UnsupportedOperationException) { null }

class PlanWorker(c:Context,p:WorkerParameters):Worker(c,p) {
    override fun doWork():Result {
        PlanSync.run(applicationContext) { !isStopped }
        return Result.success()
    }
}
