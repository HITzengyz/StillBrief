package com.focusinbox.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.time.LocalDate

internal data class DatedSlot(val date:LocalDate,val slot:Slot) {
    val start get()=date.zero()+slot.from*60000L
    val end get()=date.zero()+slot.until*60000L
}
internal data class Agenda(val current:DatedSlot?,val next:DatedSlot?) {
    val edge get()=current?.end ?: next?.start ?: 0L
}

// Seek directly to today, then read only as far as the next scheduled day.
internal fun Store.agenda(now:Long,b:TimeBook?=null):Agenda {
    val projects by lazy { b ?: book(dayOf(now)) }
    val today=dayOf(now)
    var current:DatedSlot?=null
    readableDatabase.rawQuery("""SELECT name,value FROM meta WHERE name BETWEEN ? AND 'plan/9999-12-31'
        AND instr(value,'"slots":')>0 ORDER BY name""",arrayOf("plan/"+today)).use { cursor ->
        while(cursor.moveToNext()) {
            val date=LocalDate.parse(cursor.getString(0).removePrefix("plan/"))
            val slots=TimeBookJson.readPlan(JSONObject(cursor.getString(1)).getJSONObject("day").getJSONArray("slots"))
            for(slot in slots) {
                if(projects.project(slot.project)?.hidden!=false) continue
                val event=DatedSlot(date,slot)
                if(event.start>now) return Agenda(current,event)
                if(event.end>now) current=event
            }
        }
    }
    return Agenda(current,null)
}

internal fun Store.replacePlan(date:LocalDate,expected:List<Slot>,next:List<Slot>,now:Long=System.currentTimeMillis()):Boolean=transaction {
    val b=book(date)
    val d=b.day(date)
    val sorted=next.sortedBy { it.from }
    if(d.slots!=expected || !sorted.isValidPlan() || sorted.any { b.project(it.project)==null }) return@transaction false
    // Editing or copying a plan into the current time must never start a timer retroactively.
    val minute=((now-date.zero())/60000L).toInt()
    if(autoAgenda() && dayOf(now)==date) set("agendaAfter",now.toString())
    putDay(date,d.withPlan(sorted,minute))
    true
}

internal fun Store.autoAgenda()=value("agendaAfter")!=null
internal fun Store.autoAgenda(enabled:Boolean,now:Long=System.currentTimeMillis())=transaction {
    set("agendaAfter",if(enabled) now.toString() else null)
    if(!enabled) set("agendaOwner",null)
}

// A boundary is consumed once, including when another task (even paused) occupies it.
// Never stop a manual timer, assign credit for a missed slot, or count an auto stop as "Done".
internal fun Store.applyAgenda(now:Long,minutes:Int):Long=transaction {
    val agenda=agenda(now)
    val after=value("agendaAfter")?.toLong() ?: return@transaction agenda.edge
    val event=agenda.current
    val owner=value("agendaOwner")?.let { JSONObject(it) }
    if(owner!=null) {
        val id=owner.getString("log")
        val end=owner.getLong("end")
        val log=book(dayOf(now)).current
        if(log?.id!=id || now>=end || event?.slot?.id!=owner.getString("slot") || event.slot.project!=log.project) {
            set("agendaOwner",null)
            if(log!=null && log.id==id) taskCommand(TaskAction.STOP,log.project,id,minutes,minOf(now,end))
        } else if(end!=event.end) {
            set("agendaOwner",owner.put("end",event.end).toString())
        }
    }
    if(event!=null && event.start>after) {
        set("agendaAfter",event.start.toString())
        if(!hasTask() && taskCommand(TaskAction.START,event.slot.project,null,minutes,now,event.slot.title)) {
            set("agendaOwner",JSONObject().put("log",book(dayOf(now)).current!!.id).put("end",event.end)
                .put("slot",event.slot.id).toString())
        }
    }
    agenda.edge
}

internal object AgendaAlarm {
    @Volatile var edge=0L
        private set
    fun arm(c:Context,at:Long) {
        if(at==0L && edge==0L) return
        edge=at
        val alarm=c.getSystemService(AlarmManager::class.java)
        val trigger=PendingIntent.getBroadcast(c,14,Intent(c,AgendaReceiver::class.java).setAction(AgendaReceiver.EDGE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if(at>0) scheduleWakeup(c,alarm,at,trigger) else alarm.cancel(trigger)
    }
}

class AgendaReceiver : BroadcastReceiver() {
    companion object { internal const val EDGE="com.focusinbox.app.AGENDA_EDGE" }
    override fun onReceive(c:Context,intent:Intent) {
        if(intent.action!=EDGE && intent.action!=AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED) return
        val result=goAsync()
        FocusWidgets.execute {
            try { TimerEngine.agendaChanged(c.applicationContext) } finally { result.finish() }
        }
    }
}
