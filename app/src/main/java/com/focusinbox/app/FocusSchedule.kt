package com.focusinbox.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** One alarm for the next start, regardless of how many daily windows are configured. */
internal object FocusSchedule {
    fun arm(c: Context,next: Long) {
        val alarm=c.getSystemService(AlarmManager::class.java)
        val trigger=PendingIntent.getBroadcast(c,2,Intent(c,FocusScheduleReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if(next==0L) alarm.cancel(trigger) else scheduleWakeup(c,alarm,next,trigger)
    }
}

internal fun scheduleWakeup(c: Context,alarm: AlarmManager,at: Long,trigger: PendingIntent) {
    if(TimerEngine.exact(c)) {
        try {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,trigger)
            return
        } catch(_: SecurityException) { /* Exact alarms can be revoked between checking and scheduling. */ }
    }
    alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,at,trigger)
}

class FocusScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context,intent: Intent) {
        val result=goAsync()
        val app=context.applicationContext
        FocusWidgets.execute { try { TimerEngine.restore(app) } finally { result.finish() } }
    }
}

internal fun Store.nextSchedule(): Long=readableDatabase.rawQuery(
    "SELECT COALESCE(MIN(nextStart),0) FROM presets WHERE nextStart>0",null
).use { it.moveToFirst(); it.getLong(0) }

/** A late alarm can arrive after the session that occupied its slot has ended.
 * Keep an adjacent start at the exact end, and occurrences after the real end. */
internal fun Store.skipOccupiedStarts(end: Long) {
    val skipped=readableDatabase.rawQuery("SELECT id,startMinute FROM presets WHERE nextStart>0 AND nextStart<?",
        arrayOf(end.toString())).use { c ->
        buildList { while(c.moveToNext()) add(c.getLong(0) to c.getInt(1)) }
    }
    for((id,minute) in skipped)
        writableDatabase.execSQL("UPDATE presets SET nextStart=? WHERE id=?",arrayOf(nextWallTime(minute,end-1),id))
}

/** Claim an occurrence and start its timer atomically. Replayed broadcasts cannot restart a stopped window. */
internal fun Store.runSchedules(now: Long,zoneChanged: Boolean=false,ready: (DeliveryTarget)->Boolean): Boolean=transaction {
    val sql="SELECT id,nextStart FROM presets WHERE startMinute>=0"+
        (if(zoneChanged) "" else " AND nextStart<=?")+" ORDER BY nextStart DESC,id"
    val due=readableDatabase.rawQuery(sql,if(zoneChanged) null else arrayOf(now.toString())).use { c ->
        buildList { while(c.moveToNext()) add(c.getLong(0) to c.getLong(1)) }
    }
    var started=false
    for((id,at) in due) {
        val plan=preset(id) ?: continue
        writableDatabase.execSQL("UPDATE presets SET nextStart=? WHERE id=?",arrayOf(nextWallTime(plan.startMinute,now),id))
        if(zoneChanged || started || timer().state!="IDLE") continue
        // After several missed days, only the current local window can still be in progress.
        val minute=minuteOfDay(now)
        val from=plan.startMinute
        val stop=plan.limit.until
        val active=if(from<stop) minute in from until stop else minute>=from || minute<stop
        if(at<=0 || !active || !ready(plan.target)) continue
        startFocus(plan.minutes,plan.mode,now,plan)
        started=true
    }
    started
}
