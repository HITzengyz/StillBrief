package com.focusinbox.app

import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.widget.*
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeParseException

internal fun MainActivity.fields()=LinearLayout(this).apply {
    orientation=LinearLayout.VERTICAL; setPadding(dp(20),dp(4),dp(20),dp(8))
}
internal fun MainActivity.editor(title: Int,body: LinearLayout,extra: Int?=null,
    other: ()->Unit={},save: ()->Boolean) {
    val dialog=alert().setTitle(tr(title)).setView(ScrollView(this).apply { addView(body) })
        .setPositiveButton(tr(R.string.task_save),null).setNegativeButton(tr(R.string.cancel),null)
        .apply { if(extra!=null) setNeutralButton(tr(extra)) { _,_ -> other() } }.show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        if(save()) { dialog.dismiss(); TimerEngine.agendaChanged(this); show(TODAY_PAGE) }
    }
}
internal fun MainActivity.number(title: String,value: Int,body: LinearLayout)=field(title,value.toString(),parent=body).apply {
    inputType=InputType.TYPE_CLASS_NUMBER; setSelectAllOnFocus(true)
}
internal fun MainActivity.choices(title: Int,values: List<String>,index: Int,body: LinearLayout): MintSpinner {
    label(tr(title),14f,true,body)
    return MintSpinner(this,values,index,tr(title)).also { body.addView(it,LinearLayout.LayoutParams(-1,-2)) }
}
internal fun MainActivity.finishOptions(p: Project,log: TaskLog) {
    val actions=buildList {
        if(p.kind=="work") add(R.string.task_done to TaskAction.DONE)
        add(R.string.task_stop to TaskAction.STOP)
        add(R.string.work_finish to TaskAction.STOP)
        add(R.string.task_discard to TaskAction.DISCARD)
    }
    alert().setTitle(p.title(this)).setItems(actions.map { tr(it.first) }.toTypedArray()) { _,i ->
        val a=actions[i].second
        if(actions[i].first==R.string.work_finish) {
            if(TimerEngine.task(this,TaskAction.STOP,p.id,log.id)) {
                show(TODAY_PAGE)
                editWorkNote(workKey(p.id,log.label)) { show(TODAY_PAGE) }
            } else toast(tr(R.string.task_stale))
            return@setItems
        }
        if(a==TaskAction.DISCARD) alert().setTitle(tr(R.string.task_discard)+"?")
            .setPositiveButton(tr(R.string.confirm)) { _,_ -> taskAction(a,p.id,log.id) }
            .setNegativeButton(tr(R.string.cancel),null).show()
        else taskAction(a,p.id,log.id)
    }.show()
}

internal fun MainActivity.dayNotes(k: LocalDate,d: TaskDay) {
    val body=fields()
    val first=field(tr(R.string.task_first),d.focus,multiline=true,parent=body).apply { filters=arrayOf(InputFilter.LengthFilter(140)) }
    val review=field(tr(R.string.task_review),d.review,multiline=true,parent=body).apply { filters=arrayOf(InputFilter.LengthFilter(280)) }
    editor(R.string.nav_today,body) {
        Store(this).use { db -> db.editDay(k) { it.copy(focus=first.text.toString(),review=review.text.toString()) } }
        true
    }
}

internal fun MainActivity.budgets(k: LocalDate,b: TimeBook,d: TaskDay) {
    val body=fields()
    val entries=b.visible.associate { it.id to number(it.title(this),d.budget[it.id] ?: it.daily,body) }
    editor(R.string.task_budget,body) {
        val budget=entries.mapValues { it.value.text.toString().toIntOrNull() ?: -1 }
        if(budget.values.any { it !in 0..1440 }) { toast(tr(R.string.task_invalid_budget)); false }
        else {
            Store(this).use { db -> db.editDay(k) { it.copy(budget=it.budget+budget) } }
            true
        }
    }
}
internal fun MainActivity.projectList(b: TimeBook) {
    val items=b.projects.map { it.title(this)+if(it.hidden) " · "+tr(R.string.task_hidden) else "" }
    alert().setTitle(tr(R.string.task_items)).setItems((items+("＋ "+tr(R.string.task_new))).toTypedArray()) { _,i ->
        editProject(b,b.projects.getOrNull(i))
    }.setNegativeButton(tr(R.string.close),null).show()
}
internal fun MainActivity.editProject(b: TimeBook,old: Project?) {
    val body=fields()
    val name=field(tr(R.string.task_name),old?.title(this).orEmpty(),parent=body).apply { filters=arrayOf(InputFilter.LengthFilter(18)) }
    val kinds=listOf("work","hobby","rest")
    val kind=choices(R.string.task_type,listOf(tr(R.string.task_work),tr(R.string.task_hobby),tr(R.string.task_rest)),
        kinds.indexOf(old?.kind ?: "hobby"),body)
    val daily=number(tr(R.string.task_daily),old?.daily ?: 30,body)
    val target=number(tr(R.string.task_weekly),old?.target ?: 0,body)
    val unit=choices(R.string.task_unit,listOf(tr(R.string.task_minutes),tr(R.string.task_days)),if(old?.unit=="days") 1 else 0,body)
    val period=old?.let { Store(this).use { db -> db.taskMinutes(it.id) } }
    val policy=choices(R.string.task_period,listOf(tr(R.string.task_default_interval),tr(R.string.task_none),tr(R.string.task_custom)),
        when(period) { null -> 0; 0 -> 1; else -> 2 },body)
    val custom=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; body.addView(this) }
    val duration=number(tr(R.string.task_interval_minutes),period?.takeIf { it>0 } ?: settings.minutes,custom)
    fun visibility() { custom.visibility=if(policy.selectedItemPosition==2) android.view.View.VISIBLE else android.view.View.GONE }
    visibility()
    policy.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        override fun onItemSelected(parent: AdapterView<*>?,view: android.view.View?,position: Int,id: Long) = visibility()
    }
    fun invalid(): Boolean { toast(tr(R.string.task_invalid_project)); return false }
    editor(if(old==null) R.string.task_new else R.string.task_items,body,
        if(old!=null && !old.hidden) R.string.task_hide else null,other={
            if(old!=null && Store(this).use { it.saveProject(old.copy(hidden=true)) }) {
                PlanSync.push(this); TimerEngine.agendaChanged(this); show(TODAY_PAGE)
            } else invalid()
        }) {
        val title=name.text.toString().trim()
        val days=unit.selectedItemPosition==1
        val minutes=daily.text.toString().toIntOrNull() ?: -1
        val goal=target.text.toString().toIntOrNull() ?: -1
        if(title.isEmpty() || minutes !in 0..1440 || goal !in 0..(if(days) 7 else 10080)) invalid()
        else {
            val stored=if(old!=null && title==old.title(this)) old.name else title
            val p=Project(old?.id ?: newId(),stored,kinds[kind.selectedItemPosition],minutes,
                if(days) "days" else "min",goal,old?.color ?: (b.projects.size%8))
            val interval=when(policy.selectedItemPosition) {
                0 -> null
                1 -> 0
                else -> duration.text.toString().toIntOrNull()?.takeIf { it in 1..180 }
                    ?: run { toast(tr(R.string.task_interval_minutes)); return@editor false }
            }
            Store(this).use { it.saveProject(p,interval=interval) }.also { if(it) PlanSync.push(this) } || invalid()
        }
    }
}

internal fun MainActivity.recordEditor(k: LocalDate,b: TimeBook,old: TaskLog?,range:Pair<Int,Int>?=null,selected:String?=null) {
    val body=fields()
    val projects=b.projects.filter { !it.hidden || it.id==old?.project }
    val picker=choices(R.string.task_plan,projects.map { it.title(this) },projects.indexOfFirst { it.id==(old?.project ?: selected) }.coerceAtLeast(0),body)
    val now=System.currentTimeMillis()
    val midnight=k.atStartOfDay(plannerZone).toInstant().toEpochMilli()
    val start=old?.start ?: range?.let { midnight+it.first*60000L } ?: if(k==dayOf(now)) maxOf(midnight,now-1800000) else midnight+9*3600000
    val end=old?.end ?: range?.let { midnight+it.second*60000L } ?: minOf(now,start+1800000)
    fun clock(id: Int,t: Long)=field(tr(id)+" (HH:mm)",planTime(t),parent=body).apply {
        inputType=InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
        setSelectAllOnFocus(true)
    }
    val from=clock(R.string.task_begin,start)
    val to=clock(R.string.task_until,end)
    val done=Switch(this).apply {
        text=tr(R.string.task_confirm_done); isChecked=old?.done==true
        minimumHeight=dp(52); UiStyle.toggle(this)
    }
    body.addView(done)
    picker.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        override fun onItemSelected(parent: AdapterView<*>?,view: android.view.View?,position: Int,id: Long) {
            done.visibility=if(projects[position].kind=="work") android.view.View.VISIBLE else android.view.View.GONE
        }
    }
    fun invalid(): Boolean { toast(tr(R.string.task_record_invalid)); return false }
    editor(if(old==null) R.string.task_add_record else R.string.task_edit_record,body,if(old!=null) R.string.delete else null,other={
        alert().setTitle(tr(R.string.task_delete_record)).setNegativeButton(tr(R.string.cancel),null)
            .setPositiveButton(tr(R.string.delete)) { _,_ ->
                if(!Store(this).use { it.saveRecord(k,null,old,System.currentTimeMillis()) }) invalid()
                TimerEngine.agendaChanged(this); show(TODAY_PAGE)
            }.show()
    }) {
        try {
            val p=projects[picker.selectedItemPosition]
            val same=old!=null && from.text.toString()==planTime(start) && to.text.toString()==planTime(end)
            fun parse(input: EditText)=LocalTime.parse(input.text.toString()).atDate(k).atZone(plannerZone).toInstant().toEpochMilli()
            val a=if(same) start else parse(from)
            val z=if(same) end else parse(to).let { if(it<a || (it==a && range?.second==1440)) it+86400000L else it }
            val record=TaskLog(p.id,a,old?.id ?: newId(),null,if(same) old!!.seconds else (z-a)/1000,z,p.kind=="work" && done.isChecked,
                if(same) old!!.parts else emptyList(),if(p.id==old?.project) old.label else "")
            Store(this).use { it.saveRecord(k,record,old,System.currentTimeMillis()) } || invalid()
        } catch(_: DateTimeParseException) { invalid() }
    }
}

internal fun MainActivity.taskShortcuts() {
    val b=Store(this).use { it.book() }
    val body=fields()
    val projects=b.visible
    val pickers=PlannerWidget.shortcuts(this,b).map { project ->
        choices(R.string.task_plan,projects.map { it.title(this) },projects.indexOf(project),body)
    }
    val d=alert().setTitle(tr(R.string.task_slots)).setView(body).setPositiveButton(tr(R.string.task_save),null)
        .setNegativeButton(tr(R.string.cancel),null).show()
    d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val ids=pickers.map { projects[it.selectedItemPosition].id }
        if(ids.distinct().size!=ids.size) toast(tr(R.string.task_duplicate))
        else {
            getSharedPreferences("settings",android.content.Context.MODE_PRIVATE).edit().putString("taskSlots",ids.joinToString(",")).apply()
            d.dismiss()
            plannerRevision.incrementAndGet()
            FocusWidgets.refresh(this)
        }
    }
}
