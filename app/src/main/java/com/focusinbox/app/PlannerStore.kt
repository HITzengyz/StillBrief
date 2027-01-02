package com.focusinbox.app

import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicLong

/** Planner edits and any linked focus change share a single inbox.db transaction. */
internal val plannerRevision = AtomicLong()
private const val ACTIVE_DAY = "taskDay"
private const val OWNER = "taskOwner"
private const val FOLLOW = "taskFollow"

internal fun Store.value(key: String): String? = readableDatabase.rawQuery(
    "SELECT value FROM meta WHERE name=?",arrayOf(key)).use { if(it.moveToFirst()) it.getString(0) else null }
internal fun Store.set(key: String,value: String?) {
    if(value==null) writableDatabase.delete("meta","name=?",arrayOf(key))
    else writableDatabase.execSQL("INSERT OR REPLACE INTO meta(name,value) VALUES(?,?)",arrayOf(key,value))
    plannerRevision.incrementAndGet()
}
internal fun Store.followTasks() = value(FOLLOW)=="1"
internal fun Store.followTasks(enabled: Boolean) = transaction {
    set(FOLLOW,if(enabled) "1" else null)
    if(!enabled) set(OWNER,null)
}
internal fun Store.hasTask() = value(ACTIVE_DAY)!=null
internal fun Store.taskMinutes(id: String) = value("taskMinutes/$id")?.toInt()
internal fun Store.taskOwned() = value(OWNER)!=null

// One JSON row per day. Opening Today needs a week plus the running day, never the entire archive.
internal fun Store.book(date: LocalDate? = dayOf()): TimeBook {
    val filter=if(date==null) "name GLOB 'plan/*'" else
        "name='plan/goals' OR name BETWEEN ? AND ? OR name='plan/'||(SELECT value FROM meta WHERE name='taskDay')"
    val args=date?.let { arrayOf("plan/"+it.monday().minusDays(1),"plan/"+it.monday().plusDays(7)) }
    val rows=JSONObject()
    readableDatabase.rawQuery("SELECT name,value FROM meta WHERE $filter",args).use { c ->
        while(c.moveToNext()) rows.put(c.getString(0).removePrefix("plan/"),JSONObject(c.getString(1)))
    }
    return TimeBookJson.decode(rows)
}
internal fun Store.putDay(k: LocalDate,d: TaskDay) {
    val active=d.logs.singleOrNull { it.end==null }
    if(active!=null) set(ACTIVE_DAY,k.toString())
    else if(value(ACTIVE_DAY)==k.toString()) set(ACTIVE_DAY,null)
    set("plan/$k",TimeBookJson.day(k,d.copy(rev=newId())).toString())
}
internal fun Store.editDay(k: LocalDate, edit: (TaskDay)->TaskDay) = transaction {
    putDay(k,edit(book(k).day(k)))
}
internal fun Store.saveProject(p: Project,k: LocalDate=dayOf(),interval: Int?=taskMinutes(p.id)): Boolean = transaction {
    val book=book(k)
    val old=book.project(p.id)
    val projects=if(old==null) book.projects+p else book.projects.map { if(it.id==p.id) p else it }
    val visible=projects.filterNot { it.hidden }
    if(projects.size>30 || visible.isEmpty() || visible.distinctBy { it.name }.size!=visible.size ||
        visible.count { it.kind=="rest" }>1 || (p.hidden && book.current?.project==p.id)) return@transaction false
    require(interval==null || interval in 0..180)
    set("taskMinutes/"+p.id,interval?.toString())
    set("plan/goals",TimeBookJson.goals(projects,newId()).toString())
    val day=book.days[k]
    if(day!=null && (old?.daily!=p.daily || old.hidden!=p.hidden)) {
        putDay(k,day.copy(budget=if(p.hidden) day.budget-p.id else day.budget+(p.id to p.daily)))
    }
    true
}
internal fun Store.saveRecord(k: LocalDate,record: TaskLog?,old: TaskLog?,now: Long): Boolean = transaction {
    val b=book(k)
    val d=b.day(k)
    if(old!=null && (old.end==null || old !in d.logs)) return@transaction false
    val logs=d.logs.filter { it.id!=old?.id }
    if(record!=null && (record.end==null || record.end>now || record.start>=record.end ||
        dayOf(record.start)!=k || logs.size>=80 || b.overlaps(record) || b.project(record.project)==null)) return@transaction false
    putDay(k,d.freeze().copy(logs=if(record==null) logs else (logs+record).sortedBy { it.start }))
    true
}
internal fun Store.importPlanner(incoming: TimeBook): Int = transaction {
    val existing=book(null)
    val merged=existing.merge(incoming)
    if(existing.goalsRev==null && incoming.goalsRev!=null)
        set("plan/goals",TimeBookJson.goals(merged.projects,incoming.goalsRev).toString())
    val added=incoming.days-existing.days.keys
    if(autoAgenda() && dayOf() in added) set("agendaAfter",System.currentTimeMillis().toString())
    added.forEach { (k,d) -> putDay(k,d) }
    added.size
}

private fun Store.updateTask(b: TimeBook,log: TaskLog,action: TaskAction,at: Long) {
    val key=dayOf(log.start)
    val d=b.day(key)
    putDay(key,d.copy(logs=d.logs.mapNotNull {
        if(it!=log) it else if(action==TaskAction.DISCARD) null else it.change(action,at)
    }))
}

// Focus controls, including the old widgets, affect the ledger only when this task started the loop.
internal fun Store.focusChanged(action: TaskAction,now: Long) {
    val owner=value(OWNER) ?: return
    val b=book(dayOf(now))
    b.current?.takeIf { it.id==owner }?.let { updateTask(b,it,action,now) }
    if(action==TaskAction.STOP) set(OWNER,null)
}

internal fun Store.taskCommand(action: TaskAction,project: String,expected: String?,minutes: Int,
                               now: Long=System.currentTimeMillis(),label:String=""): Boolean = transaction {
    val key=dayOf(now)
    val linked=followTasks()
    if(linked) advanceTimer(now=now)
    val b=book(key)
    val current=b.current
    // Include the log ID in every widget command. Old buttons must never affect a later task.
    if(current?.id!=expected) return@transaction false
    if(action==TaskAction.START) {
        val d=b.day(key)
        if(b.project(project)?.hidden!=false || d.logs.size>=80 || current?.project==project) return@transaction false
        if(current!=null) {
            updateTask(b,current,TaskAction.STOP,now)
            if(taskOwned()) { set(OWNER,null); stopFocus(now) }
        }
        val next=TaskLog(project,now,label=label)
        rememberTask(next)
        val today=if(current!=null && dayOf(current.start)==key) book(key).day(key) else d
        putDay(key,today.freeze().copy(logs=today.logs+next))
        val period=taskMinutes(project) ?: minutes
        if(linked && period>0 && timer().state=="IDLE") {
            set(OWNER,next.id)
            startFocus(period,FocusMode.LOOP,now)
        }
    } else {
        if(current==null || current.project!=project ||
            (action==TaskAction.PAUSE && current.running==null) ||
            (action==TaskAction.RESUME && current.running!=null) ||
            (action==TaskAction.DONE && b.project(project)?.kind!="work")) return@transaction false
        updateTask(b,current,action,now)
        if(value(OWNER)==current.id) {
            // A later copy of this completed session must not undo a local discard.
            if(action==TaskAction.DISCARD && relayCurrent()?.optString("session")==current.id)
                set("relaySeen/"+current.id,now.toString())
            set(OWNER,null)
            when(action) {
                TaskAction.PAUSE -> { pauseFocus(now); set(OWNER,current.id) }
                TaskAction.RESUME -> { startFocus(minutes,FocusMode.LOOP,now); set(OWNER,current.id) }
                else -> stopFocus(now)
            }
        }
    }
    true
}
