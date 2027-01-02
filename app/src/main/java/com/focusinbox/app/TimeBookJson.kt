package com.focusinbox.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** The Shixu v0.1 row format. Only planning fields enter an export. */
internal object TimeBookJson {
    private val idPattern = Regex("[a-zA-Z0-9_-]{1,64}")
    private fun String.validId() = matches(idPattern) && this !in setOf("__proto__","constructor","toString","valueOf","hasOwnProperty","isPrototypeOf","propertyIsEnumerable","toLocaleString")
    private fun JSONObject.str(name: String, max: Int=64): String =
        requireNotNull(get(name) as? String).also { require(it.length<=max) }
    private fun JSONObject.id(name: String) = str(name).also { require(it.validId()) }
    private fun JSONObject.number(name: String, max: Long=8640000000000000L): Long {
        val n = get(name)
        require(n is Long || n is Int)
        return (n as Number).toLong().also { require(it in 0..max) }
    }
    private fun JSONObject.instant(name: String) = if(get(name)==JSONObject.NULL) null else number(name)
    private fun <T> JSONArray.items(limit: Int, block: (JSONObject)->T): List<T> {
        require(length()<=limit)
        return List(length()) { block(getJSONObject(it)) }
    }
    private fun row(type: String,key: String,rev: String) =
        JSONObject().put("type",type).put("key",key).put("rev",rev)

    fun goals(projects: List<Project>,rev: String) = row("goals","goals",rev).put("projects",
        JSONArray(projects.map { p -> JSONObject().put("id",p.id).put("name",p.name).put("kind",p.kind)
            .put("daily",p.daily).put("unit",p.unit).put("target",p.target).put("color",p.color).put("hidden",p.hidden) }))

    fun plan(slots:List<Slot>)=JSONArray(slots.map { s ->
        JSONObject().put("id",s.id).put("project",s.project).put("from",s.from).put("until",s.until).put("title",s.title)
            .apply { if(s.fixed) put("fixed",true) }
    })
    fun readPlan(array:JSONArray)=array.items(96) {
        Slot(it.id("project"),it.number("from",1439).toInt(),it.number("until",1440).toInt(),it.str("title"),it.id("id"),
            if(it.has("fixed")) requireNotNull(it.get("fixed") as? Boolean) else false)
    }.also { require(it.isValidPlan()) }

    fun day(key: LocalDate,d: TaskDay) = row("day",key.toString(),d.rev).put("day",
        JSONObject().put("focus",d.focus).put("review",d.review).put("budget",JSONObject(d.budget))
            .apply {
                if(d.slots.isNotEmpty()) put("slots",plan(d.slots))
                d.baseline?.let { put("baseline",plan(it)) }
            }
            .put("logs",JSONArray(d.logs.map { l ->
                JSONObject().put("id",l.id).put("project",l.project).put("start",l.start).put("end",l.end ?: JSONObject.NULL)
                    .put("running",l.running ?: JSONObject.NULL).put("seconds",l.seconds).put("done",l.done)
                    .apply {
                        if(l.label.isNotEmpty()) put("label",l.label)
                        if(l.parts.isNotEmpty()) put("parts",JSONArray(l.parts.map { JSONObject().put("a",it.start).put("z",it.end) }))
                    }
            })))

    fun encode(book: TimeBook): String = JSONObject().apply {
        put("goals",goals(book.projects,book.goalsRev ?: newId()))
        book.days.forEach { (k,d) -> put(k.toString(),day(k,d)) }
    }.toString()

    fun parseDay(date: LocalDate,r: JSONObject): TaskDay {
        require(r.str("type")=="day" && r.str("key")==date.toString())
        val d=r.getJSONObject("day")
        val raw=d.getJSONObject("budget")
        require(raw.length()<=30)
        val budget=raw.keys().asSequence().associateWith { key ->
            require(key.validId())
            raw.number(key,1440).toInt()
        }
        val logs=d.getJSONArray("logs").items(80) { l ->
            val start=l.number("start")
            val end=l.instant("end")
            val running=l.instant("running")
            require(dayOf(start)==date && (end==null || (running==null && end>=start)) && (running==null || running>=start))
            val parts=if(l.has("parts")) l.getJSONArray("parts").items(4096) { part ->
                Stretch(part.number("a"),part.number("z")).also { require(it.start>=start && it.end>=it.start && it.end<=(end ?: running ?: Long.MAX_VALUE)) }
            } else emptyList()
            require(parts.zipWithNext().all { (a,b) -> a.end<=b.start })
            TaskLog(l.id("project"),start,l.id("id"),running,l.number("seconds",31536000),end,l.optBoolean("done"),
                parts,if(l.has("label")) l.str("label") else "")
        }
        return TaskDay(budget,d.str("focus",140),d.str("review",280),logs,r.id("rev"),
            if(d.has("slots")) readPlan(d.getJSONArray("slots")) else emptyList(),
            if(d.has("baseline")) readPlan(d.getJSONArray("baseline")) else null)
    }

    fun decode(rows: JSONObject): TimeBook {
        val g = if(rows.has("goals")) rows.getJSONObject("goals") else null
        if(g!=null) require(g.str("key")=="goals" && g.str("type")=="goals")
        val projects = g?.getJSONArray("projects")?.items(30) { p ->
            val unit = p.str("unit")
            val kind = p.str("kind")
            require(unit in listOf("min","days") && kind in listOf("work","hobby","rest"))
            Project(p.id("id"),p.str("name",18).also { require(it.isNotBlank()) },kind,p.number("daily",1440).toInt(),
                unit,p.number("target",if(unit=="days") 7 else 10080).toInt(),p.number("color",7).toInt(),p.optBoolean("hidden"))
        } ?: Project.defaults
        require(projects.any { !it.hidden } && projects.distinctBy { it.id }.size==projects.size)
        require(projects.count { !it.hidden && it.kind=="rest" }<=1)
        val days = rows.keys().asSequence().filter { it!="goals" }.associate { key ->
            require(key.length==10)
            val date=LocalDate.parse(key)
            date to parseDay(date,rows.getJSONObject(key))
        }
        require(days.values.sumOf { d -> d.logs.count { it.end==null } }<=1)
        return TimeBook(projects,days,g?.id("rev"))
    }

    fun csv(book: TimeBook,now: Long): String = buildString {
        append("\uFEFF日期,今日重点,预算分钟,实际分钟,奖励分钟,分项实际用时,时间明细,今日回顾,排程分钟,日程安排,原计划\r\n")
        val fmt=DateTimeFormatter.ofPattern("HH:mm").withZone(plannerZone)
        for((key,d) in book.days.toSortedMap()) {
            val totals=book.projects.filter { d.spent(it.id,now)>0 }.joinToString("，") { it.name+" "+taskClock(d.spent(it.id,now)) }
            val logs=d.logs.joinToString("\n") {
                fmt.format(Instant.ofEpochMilli(it.start))+"–"+(it.end?.let { end -> fmt.format(Instant.ofEpochMilli(end)) } ?: "…")+
                    " "+book.project(it.project)?.name+" "+taskClock(it.elapsed(now))
            }
            fun describe(slots:List<Slot>)=slots.joinToString("\n") { it.range()+" "+it.title.ifBlank { book.project(it.project)?.name.orEmpty() } }
            append(listOf(key,d.focus,d.budget.values.sum(),d.logs.sumOf { it.elapsed(now) }/60,
                d.reward(book.projects,now)/60,totals,logs,d.review,d.slots.sumOf { it.minutes },describe(d.slots),describe(d.baseline ?: d.slots)).joinToString(",") {
                val s=it.toString()
                val prefix=if(s.trimStart().firstOrNull() in listOf('=','+','-','@')) "'" else ""
                "\""+prefix+s.replace("\"","\"\"")+"\""
            })
            append("\r\n")
        }
    }
}
