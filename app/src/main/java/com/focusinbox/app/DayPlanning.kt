package com.focusinbox.app

import java.time.LocalDate

internal data class Shift(val delay:Int,val slots:List<Slot>,val moved:List<Pair<Slot,Slot>>)

/** Offer a preview only after work has actually ended and overtaken another
 * plan. Keep completed work and fixed appointments anchored. No partial moves. */
internal fun TaskDay.shiftAfterOverrun(date:LocalDate,now:Long):Shift? {
    if(logs.any { it.end==null }) return null
    val last=logs.maxByOrNull { it.end!! } ?: return null
    val midnight=date.zero()
    val start=((last.start-midnight)/60_000).toInt()
    val plan=slots.firstOrNull { it.contains(start) && it.project==last.project &&
        (last.label.isBlank() || it.title.isBlank() || it.title==last.label) } ?: return null
    val end=last.parts.lastOrNull()?.end ?: last.end!!
    if(end>now || end<=midnight+plan.until*60_000L || end>date.plusDays(1).zero()) return null
    val finish=((end-midnight+59_999)/60_000).toInt()
    val delay=finish-plan.until
    val (movable,anchors)=slots.partition { s ->
        s.from>=plan.until && !s.fixed && logs.none { it.project==s.project &&
            s.contains(((it.start-midnight)/60_000).toInt()) }
    }
    if(movable.none { it.from<finish }) return null
    val changes=mutableListOf<Pair<Slot,Slot>>()
    var cursor=finish
    for(s in movable) {
        var at=maxOf(cursor,s.from+delay)
        for(fixed in anchors) {
            if(at<fixed.until && fixed.from<at+s.minutes) at=fixed.until
        }
        if(at+s.minutes>1440) return null
        cursor=at+s.minutes
        changes.add(s to s.copy(from=at,until=cursor))
    }
    return Shift(delay,(anchors+changes.map { it.second }).sortedBy { it.from },changes)
}

internal fun MainActivity.previewShift(k:LocalDate,d:TaskDay,shift:Shift) {
    val b=Store(this).use { it.book(k) }
    val text=shift.moved.joinToString("\n\n") { (old,next) ->
        val title=old.display(this,b)
        title+"\n"+old.range()+"   →   "+next.range()
    }
    alert().setTitle(tr(R.string.shift_title,shift.delay))
        .setMessage(text+"\n\n"+tr(R.string.shift_hint))
        .setNegativeButton(tr(R.string.cancel),null)
        .setPositiveButton(tr(R.string.confirm)) { _,_ ->
            val current=Store(this).use { it.book(k).day(k) }
            if(current.rev!=d.rev || current.slots!=d.slots) toast(tr(R.string.task_stale))
            else commitSlots(k,d,shift.slots)
        }.show()
}

internal data class Estimate(val title:String,val days:Int,val extraSeconds:Long)

internal fun estimateOverruns(days:List<TaskDay>,now:Long):Estimate? {
    val over=mutableMapOf<Pair<String,String>,Estimate>()
    for(d in days) {
        val plans=(d.baseline ?: d.slots).filter { it.title.isNotBlank() }.groupBy { it.project to it.title }
        for((key,items) in plans) {
            val logged=d.logs.filter { it.project==key.first && it.label==key.second }.sumOf { it.elapsed(now) }
            val extra=logged-items.sumOf { it.minutes }*60L
            if(extra<=0) continue
            val old=over[key] ?: Estimate(key.second,0,0)
            over[key]=Estimate(key.second,old.days+1,old.extraSeconds+extra)
        }
    }
    return over.values.filter { it.days>=2 }.maxByOrNull { it.extraSeconds }
}
