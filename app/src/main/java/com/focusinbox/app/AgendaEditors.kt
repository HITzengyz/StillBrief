package com.focusinbox.app

import android.text.InputFilter
import android.text.InputType
import android.widget.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException
import org.json.JSONObject

internal fun MainActivity.commitSlots(k:LocalDate,d:TaskDay,next:List<Slot>):Boolean {
    val ok=Store(this).use { it.replacePlan(k,d.slots,next) }
    if(!ok) toast(tr(R.string.ag_overlap))
    else {
        PlanSync.push(this)
        planner.original=false
        TimerEngine.agendaChanged(this)
        show(TODAY_PAGE)
    }
    return ok
}

internal fun MainActivity.logRange(k:LocalDate,b:TimeBook,range:Pair<Int,Int>) {
    val last=((System.currentTimeMillis()-k.zero())/60000L).coerceAtMost(1440).toInt()
    if(range.first>=last) { toast(tr(R.string.ag_future_log)); return }
    val match=b.day(k).slots.firstOrNull { it.contains(range.first) }
    recordEditor(k,b,null,range.first to minOf(range.second,last),match?.project)
}

internal fun MainActivity.startSlot(s:Slot,current:TaskLog?) {
    val paused=current?.project==s.project && current.running==null
    if(!TimerEngine.task(this,if(paused) TaskAction.RESUME else TaskAction.START,s.project,current?.id,s.title))
        toast(tr(R.string.task_stale))
    else if(Store(this).use { it.taskOwned() } && !notificationAccess()) toast(tr(R.string.task_no_access))
    show(TODAY_PAGE,true)
}

internal fun MainActivity.pickSlot(k:LocalDate,b:TimeBook,d:TaskDay,range:Pair<Int,Int>) {
    val labels=b.visible.map { it.title(this) }+tr(R.string.ag_edit)
    alert().setTitle(slotTime(range.first)+" – "+slotTime(range.second))
        .setItems(labels.toTypedArray()) { _,i ->
            val p=b.visible.getOrNull(i)
            if(p==null) slotEditor(k,b,d,null,range)
            else commitSlots(k,d,d.slots+Slot(p.id,range.first,range.second))
        }.setNegativeButton(tr(R.string.cancel),null).show()
}

internal fun MainActivity.slotActions(k:LocalDate,b:TimeBook,d:TaskDay,s:Slot) {
    val live=b.current
    val options=mutableListOf<Pair<Int,()->Unit>>()
    fun option(label:Int,fn:()->Unit) { options.add(label to fn) }
    if(k==dayOf() && b.project(s.project)?.hidden==false) {
        if(live?.project==s.project) {
            if(live.running==null) option(R.string.quick_resume) { startSlot(s,live) }
            else option(R.string.task_pause) { taskAction(TaskAction.PAUSE,s.project,live.id) }
        } else option(R.string.task_start) { startSlot(s,live) }
    }
    if(k.zero()+s.from*60000L<System.currentTimeMillis()) option(R.string.task_add_record) { logRange(k,b,s.from to s.until) }
    option(R.string.ag_edit) { slotEditor(k,b,d,s,s.from to s.until) }
    option(R.string.delete) {
        alert().setTitle(tr(R.string.ag_remove)).setNegativeButton(tr(R.string.cancel),null)
            .setPositiveButton(tr(R.string.delete)) { _,_ -> commitSlots(k,d,d.slots-s) }.show()
    }
    alert().setTitle(s.display(this,b)+"  "+s.range()).setItems(options.map { tr(it.first) }.toTypedArray()) { _,i ->
        options[i].second()
    }.setNegativeButton(tr(R.string.close),null).show()
}

internal fun MainActivity.slotEditor(k:LocalDate,b:TimeBook,d:TaskDay,old:Slot?,range:Pair<Int,Int>) {
    val body=fields()
    val list=b.visible
    val picker=choices(R.string.task_plan,list.map { it.title(this) },list.indexOfFirst { it.id==old?.project }.coerceAtLeast(0),body)
    val name=field(tr(R.string.ag_title),old?.title.orEmpty(),parent=body).apply { filters=arrayOf(InputFilter.LengthFilter(64)) }
    fun clock(title:Int,n:Int)=field(tr(title)+" (HH:mm)",slotTime(n),parent=body).apply {
        inputType=InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
        setSelectAllOnFocus(true)
    }
    val from=clock(R.string.task_begin,range.first)
    val until=clock(R.string.task_until,range.second)
    val fixed=switchRow(body,R.string.shift_fixed,old?.fixed==true,R.id.shift_fixed) { _,_-> }
    fun minute(input:EditText):Int {
        val text=input.text.toString().trim()
        if(input===until && (text=="24:00" || text=="00:00")) return 1440
        return LocalTime.parse(text.padStart(5,'0')).toSecondOfDay()/60
    }
    editor(if(old==null) R.string.ag_new else R.string.ag_edit,body) {
        try {
            val updated=Slot(list[picker.selectedItemPosition].id,minute(from),minute(until),
                name.text.toString().trim(),old?.id ?: newId(),fixed.isChecked)
            val ok=Store(this).use { it.replacePlan(k,d.slots,d.slots.filterNot { it==old }+updated) }
            if(ok) {
                PlanSync.push(this)
                planner.original=false
                planner.viewDate=k
                planner.firstMinute=(updated.from-35).coerceAtLeast(0).toFloat()
            } else toast(tr(R.string.ag_overlap))
            ok
        } catch(_:DateTimeParseException) { toast(tr(R.string.ag_overlap)); false }
    }
}

internal fun MainActivity.agendaTools(k:LocalDate) {
    val b=Store(this).use { it.book(k) }
    val d=b.day(k)
    val options=mutableListOf<Pair<Int,()->Unit>>()
    fun option(id:Int,fn:()->Unit) { options.add(id to fn) }
    val templates=Store(this).use { JSONObject(it.value("agendaTemplates") ?: "{}") }
    val names=templates.keys().asSequence().sorted().toList()
    fun applyPlan(plan:List<Slot>) {
        if(plan.isEmpty()) { toast(tr(R.string.ag_no_plan)); return }
        if(plan.any { b.project(it.project)?.hidden!=false }) { toast(tr(R.string.ag_copy_missing)); return }
        fun apply() {
            planner.budget=false
            planner.viewDate=k
            planner.firstMinute=maxOf(0,plan.first().from-40).toFloat()
            commitSlots(k,d,plan.map { it.copy(id=newId()) })
        }
        if(d.slots.isEmpty()) apply()
        else alert().setTitle(tr(R.string.ag_replace)).setNegativeButton(tr(R.string.cancel),null)
            .setPositiveButton(tr(R.string.confirm)) { _,_ -> apply() }.show()
    }
    if(d.baseline!=null) option(if(planner.original) R.string.ag_return else R.string.ag_baseline) {
        planner.original=!planner.original; planner.budget=false; show(TODAY_PAGE,true)
    }
    option(R.string.ag_yesterday) { applyPlan(b.day(k.minusDays(1)).slots) }
    option(R.string.ag_save_template) {
        if(d.slots.isEmpty()) { toast(tr(R.string.ag_no_plan)); return@option }
        val body=fields()
        val field=field(tr(R.string.ag_name),"",parent=body).apply { filters=arrayOf(InputFilter.LengthFilter(24)) }
        editor(R.string.ag_save_template,body) {
            val name=field.text.toString().trim()
            if(name.isBlank() || templates.has(name)) { toast(tr(R.string.ag_duplicate)); false }
            else {
                templates.put(name,TimeBookJson.plan(d.slots))
                Store(this).use { it.set("agendaTemplates",templates.toString()) }
                true
            }
        }
    }
    fun select(id:Int,fn:(String)->Unit) {
        if(names.isEmpty()) { toast(tr(R.string.ag_no_template)); return }
        alert().setTitle(tr(id)).setItems(names.toTypedArray()) { _,i -> fn(names[i]) }
            .setNegativeButton(tr(R.string.cancel),null).show()
    }
    option(R.string.ag_use_template) { select(R.string.ag_use_template) { applyPlan(TimeBookJson.readPlan(templates.getJSONArray(it))) } }
    if(names.isNotEmpty()) option(R.string.ag_delete_template) {
        select(R.string.ag_delete_template) { name ->
            alert().setTitle(tr(R.string.ag_delete_template)+" · "+name).setNegativeButton(tr(R.string.cancel),null)
                .setPositiveButton(tr(R.string.delete)) { _,_ ->
                    templates.remove(name)
                    Store(this).use { it.set("agendaTemplates",templates.toString()) }
                }.show()
        }
    }
    option(R.string.sync_title) { draft.returnTo=TODAY_PAGE; show(SYNC_PAGE) }
    option(R.string.sync_day) { exportCalendar(k) }
    option(R.string.task_items) { projectList(b) }
    alert().setTitle(tr(R.string.ag_tools)).setItems(options.map { tr(it.first) }.toTypedArray()) { _,i ->
        options[i].second()
    }.setNegativeButton(tr(R.string.close),null).show()
}
