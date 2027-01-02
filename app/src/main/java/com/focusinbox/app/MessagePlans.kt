package com.focusinbox.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** A proposal is never a calendar write. The phone assigns its ID once and the
 * desktop reuses it, so two confirmations cannot silently replace a plan. */
data class PlanSuggestion(val id:String,val title:String,val date:String="",val start:String="",val end:String="",val project:String="") {
    internal fun json()=JSONObject().put("id",id).put("title",title).put("date",date).put("start",start).put("end",end)

    companion object {
        private val clock=Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")
        private val iso=Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
        fun fromModel(array:JSONArray?,notices:List<Notice>,ids:Set<Long>,summary:String):List<PlanSuggestion> {
            if(array==null || array.length()>3) return emptyList()
            return buildList {
                for(i in 0 until array.length()) {
                    val item=array.optJSONObject(i) ?: continue
                    val raw=item.opt("source")
                    if(raw !is Long && raw !is Int) continue
                    val source=(raw as Number).toLong()
                    if(source !in ids) continue
                    val n=notices.firstOrNull { it.id==source } ?: continue
                    if(VerificationCodes.containsCode(n.title,n.body)) continue
                    val title=(item.opt("title") as? String)?.trim() ?: continue
                    val date=item.opt("date") as? String ?: continue
                    val start=item.opt("start") as? String ?: continue
                    val end=item.opt("end") as? String ?: continue
                    if(title.isEmpty() || title.length>64 || title.any { it.isISOControl() } ||
                        title !in summary || VerificationCodes.containsCode("",title)) continue
                    if(date.isNotEmpty()) {
                        if(!iso.matches(date) || date.startsWith("0000")) continue
                        try { LocalDate.parse(date) } catch(_:DateTimeParseException) { continue }
                    }
                    if(start.isNotEmpty() && !clock.matches(start)) continue
                    if(end.isNotEmpty() && (start.isBlank() || end<=start || (!clock.matches(end) && end!="24:00"))) continue
                    add(PlanSuggestion("msg-"+newId(),title,date,start,end))
                }
            }.distinctBy { listOf(it.title,it.date,it.start,it.end) }
        }

        internal fun stored(o:JSONObject)=PlanSuggestion(o.getString("id"),o.getString("title"),
            o.getString("date"),o.getString("start"),o.getString("end"),o.optString("project"))

        // Older providers can omit structured fields. Start with editable text
        // only and leave dates/times for the user to choose.
        internal fun manual(id:String,text:String):PlanSuggestion {
            val first=text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            return PlanSuggestion("msg-"+sha(id).take(32),first.take(64).dropLastWhile { it.isHighSurrogate() })
        }
    }
}

internal fun Store.saveAnalysis(id:Long,from:String,selected:Selection):Boolean=transaction {
    if(!transition(id,from,if(selected.ids.isEmpty()) "EMPTY" else "READY",selected.message,ids=selected.ids.joinToString(",")))
        return@transaction false
    val proposals=selected.suggestions.filter { it.title in selected.message }.take(3).ifEmpty {
        if(selected.ids.isEmpty() || VerificationCodes.containsCode("",selected.message)) emptyList()
        else listOf(PlanSuggestion.manual("batch/"+id+"/"+get(id)!!.created,selected.message))
    }
    if(proposals.isNotEmpty()) set("briefDraft/$id",JSONArray().apply { proposals.forEach { put(it.json()) } }.toString())
    true
}

internal fun Store.suggestions(id:Long):List<PlanSuggestion> {
    val array=JSONArray(value("briefDraft/$id") ?: return emptyList())
    return (0 until array.length()).map { PlanSuggestion.stored(array.getJSONObject(it)) }
}

internal fun Store.pendingIdeas():List<PlanSuggestion> =
    readableDatabase.rawQuery("SELECT value FROM meta WHERE name GLOB 'idea/*' ORDER BY rowid",null).use { cursor ->
        buildList { while(cursor.moveToNext()) add(PlanSuggestion.stored(JSONObject(cursor.getString(0)))) }
    }

internal fun Store.scheduled(id:String):LocalDate? {
    val key=readableDatabase.rawQuery(
        """SELECT name FROM meta WHERE name BETWEEN 'plan/0001-01-01' AND 'plan/9999-12-31'
            AND instr(value,?)>0""",arrayOf(id)).use { c ->
        while(c.moveToNext()) {
            val k=LocalDate.parse(c.getString(0).removePrefix("plan/"))
            if(book(k).day(k).slots.any { it.id==id }) return@use k
        }
        null
    }
    return key
}

internal fun Store.keepIdea(item:PlanSuggestion):Boolean=transaction {
    if(scheduled(item.id)!=null) return@transaction false
    set("idea/"+item.id,item.json().put("project",item.project).toString())
    true
}

internal fun Store.scheduleIdea(date:LocalDate,slot:Slot):Boolean=transaction {
    if(scheduled(slot.id)!=null) return@transaction false
    val current=book(date).day(date).slots
    if(!replacePlan(date,current,current+slot)) return@transaction false
    set("idea/"+slot.id,null)
    true
}
