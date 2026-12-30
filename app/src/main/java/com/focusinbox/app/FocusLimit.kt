package com.focusinbox.app

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** A saved wall time is local. A running session keeps the instant calculated when it started. */
data class FocusLimit(val rounds: Int=0,val until: Int=-1) {
    init {
        require(rounds in 0..999 && until in -1..1439 && (rounds==0 || until<0))
    }
    val limited get()=rounds>0 || until>=0
    fun deadline(now: Long)=if(until<0) 0L else nextWallTime(until,now)
}

internal fun nextWallTime(minute: Int,now: Long,zone: ZoneId=ZoneId.systemDefault()): Long {
    val today=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val time=LocalTime.of(minute/60,minute%60)
    val candidate=today.atTime(time).atZone(zone).toInstant().toEpochMilli()
    return if(candidate>now) candidate else today.plusDays(1).atTime(time).atZone(zone).toInstant().toEpochMilli()
}

internal fun minuteOfDay(instant: Long)=Instant.ofEpochMilli(instant).atZone(ZoneId.systemDefault()).run { hour*60+minute }
internal fun Store.Timer.remainingLimit()=when {
    stopAt>0 -> FocusLimit(until=minuteOfDay(stopAt))
    maxRounds>0 -> FocusLimit((maxRounds-completedRounds).toInt())
    else -> FocusLimit()
}

internal fun clockText(minute: Int)="%02d:%02d".format(java.util.Locale.ROOT,minute/60,minute%60)

internal fun clockMinute(text: String): Int? {
    val match=Regex("""([01]?\d|2[0-3])[:：]?([0-5]\d)""").matchEntire(text.trim()) ?: return null
    return match.groupValues[1].toInt()*60+match.groupValues[2].toInt()
}
