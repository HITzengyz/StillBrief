package com.focusinbox.app

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.UUID

internal val plannerZone: ZoneId = ZoneId.of("Asia/Shanghai")
internal fun dayOf(at: Long = System.currentTimeMillis()): LocalDate =
    Instant.ofEpochMilli(at).atZone(plannerZone).toLocalDate()
internal fun LocalDate.monday(): LocalDate = minusDays(dayOfWeek.value - 1L)
internal fun newId() = UUID.randomUUID().toString()
internal fun taskClock(seconds: Long): String {
    val n = seconds.coerceAtLeast(0)
    return if (n >= 3600) String.format(Locale.ROOT,"%d:%02d:%02d",n/3600,n/60%60,n%60)
        else String.format(Locale.ROOT,"%02d:%02d",n/60,n%60)
}

internal data class Project(val id: String, val name: String, val kind: String, val daily: Int,
    val unit: String, val target: Int, val color: Int, val hidden: Boolean = false) {
    companion object {
        val defaults = listOf(
            Project("thesis","专注工作","work",90,"min",0,0),
            Project("go","学习","work",60,"min",900,1),
            Project("gym","健身","hobby",45,"days",3,2),
            Project("paint","画画","hobby",30,"min",120,3),
            Project("rest","自由时间","rest",120,"min",0,4)
        )
    }
}

internal data class Slot(val project:String,val from:Int,val until:Int,val title:String="",val id:String=newId(),val fixed:Boolean=false) {
    val minutes get()=until-from
    fun contains(minute:Int)=minute in from until until
}

internal fun List<Slot>.isValidPlan() = size<=96 && distinctBy { it.id }.size==size &&
    all { it.from>=0 && it.until<=1440 && it.minutes>0 && it.title.length<=64 } &&
    zipWithNext().all { (a,b) -> a.until<=b.from }

internal fun LocalDate.zero() = atStartOfDay(plannerZone).toInstant().toEpochMilli()
internal fun slotTime(minute:Int) = String.format(Locale.ROOT,"%02d:%02d",minute/60,minute%60)
internal fun Slot.range()=slotTime(from)+"–"+slotTime(until)
internal data class Stretch(val start:Long,val end:Long)
internal data class TaskLog(val project: String, val start: Long, val id: String = newId(),
    val running: Long? = start, val seconds: Long = 0, val end: Long? = null, val done: Boolean = false,
    val parts: List<Stretch> = emptyList(),val label:String="") {
    // Older records store total seconds but no individual pause boundaries.
    fun stretches(now:Long):List<Stretch> {
        val completed=if(parts.isEmpty() && seconds>0) listOf(Stretch(start,start+seconds*1000)) else parts
        return if(running!=null) completed+Stretch(running,maxOf(running,now)) else completed
    }
    fun elapsed(now: Long) = seconds + (running?.let { (now-it).coerceAtLeast(0)/1000 } ?: 0L)
    fun change(action: TaskAction, now: Long): TaskLog {
        val at = maxOf(start,now)
        return copy(parts=stretches(at).filter { it.end>it.start },seconds=elapsed(at), running=if(action==TaskAction.RESUME) at else null,
            end=if(action==TaskAction.STOP || action==TaskAction.DONE) at else null, done=action==TaskAction.DONE)
    }
}

internal enum class TaskAction { START, PAUSE, RESUME, STOP, DONE, DISCARD }
internal data class TaskDay(val budget: Map<String,Int>, val focus: String = "", val review: String = "",
    val logs: List<TaskLog> = emptyList(), val rev: String = newId(),
    val slots:List<Slot> = emptyList(), val baseline:List<Slot>? = null) {
    fun freeze()=if(baseline==null && slots.isNotEmpty()) copy(baseline=slots) else this
    fun withPlan(next: List<Slot>,minute:Int):TaskDay {
        val keep=if(slots.any { it.from<=minute } || logs.isNotEmpty()) freeze() else this
        return keep.copy(slots=next)
    }
    fun spent(id: String, now: Long) = logs.sumOf { if (it.project == id) it.elapsed(now) else 0L }
    fun reward(projects: List<Project>, now: Long) = projects.sumOf { p ->
        if (p.kind=="work" && logs.any { it.project==p.id && it.done && it.end!=null && it.seconds>0 })
            ((budget[p.id] ?: 0)*60L-spent(p.id,now)).coerceAtLeast(0) else 0L
    }
    fun allowance(p: Project, projects: List<Project>, now: Long) =
        (budget[p.id] ?: p.daily)*60L + if(p.kind=="rest") reward(projects,now) else 0L
    fun time(p: Project, projects: List<Project>, now: Long): String {
        val allowance = allowance(p,projects,now)
        val used = spent(p.id,now)
        if(p.kind=="hobby" || allowance==0L) return taskClock(used)
        return if(used>allowance) "+"+taskClock(used-allowance) else taskClock(allowance-used)
    }
}

internal data class TimeBook(val projects: List<Project> = Project.defaults,
    val days: Map<LocalDate,TaskDay> = emptyMap(), val goalsRev: String? = null) {
    val visible get() = projects.filterNot { it.hidden }
    val current = days.values.firstNotNullOfOrNull { day -> day.logs.find { it.end==null } }
    fun day(k: LocalDate) = days[k] ?: TaskDay(visible.associate { it.id to it.daily })
    fun project(id: String) = projects.firstOrNull { it.id==id }
    fun weekly(k: LocalDate, p: Project, now: Long): Long {
        val totals = (0L..6).map { days[k.monday().plusDays(it)]?.spent(p.id,now) ?: 0L }
        return if(p.unit=="days") totals.count { it>0 }.toLong() else totals.sum()/60
    }
    fun overlaps(log: TaskLog) = days.values.any { d -> d.logs.any { other ->
        other.id!=log.id && other.stretches(Long.MAX_VALUE).any { part ->
            log.start<part.end && part.start<(log.end ?: Long.MAX_VALUE)
        }
    } }
    fun merge(source: TimeBook): TimeBook {
        require(source.current==null && current==null)
        val result = TimeBook(if(goalsRev==null) source.projects else projects,source.days+days,goalsRev ?: source.goalsRev)
        val logs = result.days.values.flatMap { it.logs }.sortedBy { it.start }
        require(logs.map { it.id }.toSet().size==logs.size)
        val spans=logs.flatMap { it.stretches(it.end!!) }.sortedBy { it.start }
        require(spans.zipWithNext().none { (a,b) -> a.end>b.start })
        require(logs.all { result.project(it.project)!=null })
        require(result.days.values.all { d -> (d.slots+d.baseline.orEmpty()).all { result.project(it.project)!=null } })
        return result
    }
}
