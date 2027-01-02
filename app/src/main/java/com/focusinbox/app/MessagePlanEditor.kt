package com.focusinbox.app

import android.app.AlertDialog
import android.text.InputFilter
import android.text.InputType
import android.widget.LinearLayout
import android.widget.ScrollView
import java.time.LocalDate
import java.time.format.DateTimeParseException

internal fun MainActivity.suggestPlan(b:Batch) {
    val ideas=Store(this).use { it.suggestions(b.id) }.ifEmpty {
        listOf(PlanSuggestion.manual("batch/"+b.id+"/"+b.created,b.message))
    }
    if(ideas.size==1) reviewIdea(ideas.single())
    else alert().setTitle(tr(R.string.idea_select)).setItems(ideas.map { it.caption() }.toTypedArray()) { _,which ->
        reviewIdea(ideas[which])
    }.setNegativeButton(tr(R.string.cancel),null).show()
}

private fun PlanSuggestion.caption()=listOf(date,start,title).filter { it.isNotBlank() }.joinToString("  ")

internal fun MainActivity.pendingPlans(items:List<PlanSuggestion>) {
    val body=fields()
    val builder=alert().setTitle(tr(R.string.idea_queue)).setView(ScrollView(this).apply { addView(body) })
        .setNegativeButton(tr(R.string.close),null)
    val sheet=builder.create()
    items.forEach { item ->
        val line=row(body)
        quietAction(item.caption(),line) { sheet.dismiss();reviewIdea(item,true) }.apply {
            layoutParams=LinearLayout.LayoutParams(0,-2,1f)
        }
        planButton(tr(R.string.delete),line) {
            sheet.dismiss()
            alert().setTitle(tr(R.string.idea_delete)).setMessage(item.title).setNegativeButton(tr(R.string.cancel),null)
                .setPositiveButton(tr(R.string.delete)) { _,_ ->
                    Store(this).use { it.set("idea/"+item.id,null) }
                    show(TODAY_PAGE)
                }.show()
        }
    }
    sheet.show()
}

internal fun MainActivity.reviewIdea(item:PlanSuggestion,queued:Boolean=false) {
    fun visit(k:LocalDate,minute:Int) {
        planner.date=k.takeUnless { it==dayOf() }
        planner.week=false; planner.budget=false; planner.original=false
        planner.viewDate=k
        planner.firstMinute=(minute-35).coerceAtLeast(0).toFloat()
        show(TODAY_PAGE,true)
    }
    Store(this).use { db ->
        val exists=db.scheduled(item.id)
        if(exists!=null) {
            toast(tr(R.string.idea_exists))
            visit(exists,db.book(exists).day(exists).slots.first { it.id==item.id }.from)
            return
        }
        val previous=db.pendingIdeas().firstOrNull { it.id==item.id }
        if(!queued && previous!=null) {reviewIdea(previous,true);return}
    }
    val body=fields()
    val name=field(tr(R.string.idea_title),item.title,parent=body).apply {
        id=R.id.idea_title; filters=arrayOf(InputFilter.LengthFilter(64))
    }
    val projects=Store(this).use { it.book().visible }
    val project=choices(R.string.task_plan,projects.map { it.title(this) },projects.indexOfFirst { it.id==item.project }.coerceAtLeast(0),body)
    val date=field(tr(R.string.idea_date),item.date,parent=body).apply {
        id=R.id.idea_date; hint="YYYY-MM-DD"
        setSelectAllOnFocus(true)
    }
    val shortcuts=row(body)
    planButton(tr(R.string.nav_today),shortcuts) { date.setText(dayOf().toString()) }
    planButton(tr(R.string.idea_tomorrow),shortcuts) { date.setText(dayOf().plusDays(1).toString()) }
    val times=row(body).apply { isBaselineAligned=false }
    fun time(title:Int,value:String,viewId:Int)=field(tr(title),value,parent=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL
        times.addView(this,LinearLayout.LayoutParams(0,-2,1f).apply {
            if(viewId==R.id.idea_from) marginEnd=dp(10)
        })
    }).apply {
        id=viewId;hint="HH:mm";setSelectAllOnFocus(true)
        inputType=InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
    }
    val from=time(R.string.task_begin,item.start,R.id.idea_from)
    val until=time(R.string.task_until,item.end,R.id.idea_until)
    if(item.end.isEmpty()) label(tr(R.string.idea_duration),13f,parent=body)
    val fixed=switchRow(body,R.string.shift_fixed,item.start.isNotEmpty(),R.id.shift_fixed) { _,_-> }
    val dialog=alert().setTitle(tr(R.string.idea_convert)).setView(ScrollView(this).apply { addView(body) })
        .setPositiveButton(tr(R.string.task_save),null)
        .setNegativeButton(tr(R.string.cancel),null)
        .setNeutralButton(tr(if(queued) R.string.idea_save else R.string.idea_later),null).show()
    fun save(pending:Boolean) {
        val title=name.text.toString().trim()
        if(title.isEmpty()) { name.error=tr(R.string.idea_title);return }
        val raw=date.text.toString().trim()
        val day=try { LocalDate.parse(raw) } catch(_:DateTimeParseException) { null }
        if((!pending || raw.isNotEmpty()) && (day==null || day.year !in 1..9999)) {
            date.error=tr(R.string.idea_date);return
        }
        val begin=clockMinute(from.text.toString())
        if(begin==null && (!pending || from.text.isNotBlank())) {from.error="HH:mm";return}
        val end=when(val text=until.text.toString().trim()) {
            "00:00","24:00" -> 1440
            "" -> null
            else -> clockMinute(text)
        }
        if((end==null && until.text.isNotBlank()) || (end!=null && (begin==null || end<=begin))) {
            until.error=tr(R.string.ag_overlap);return
        }
        val ok=Store(this).use { db ->
            if(pending) db.keepIdea(item.copy(title=title,project=projects[project.selectedItemPosition].id,date=raw,start=begin?.let(::slotTime).orEmpty(),end=end?.let(::slotTime).orEmpty()))
            else db.scheduleIdea(day!!,Slot(projects[project.selectedItemPosition].id,begin!!,end ?: minOf(1440,begin+30),title,item.id,fixed.isChecked))
        }
        if(!ok) {toast(tr(if(pending) R.string.idea_exists else R.string.idea_conflict));return}
        dialog.dismiss()
        if(pending) {
            toast(tr(R.string.idea_queued))
            if(queued) show(TODAY_PAGE)
        } else {
            PlanSync.push(this); TimerEngine.agendaChanged(this)
            visit(day!!,begin!!)
        }
    }
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { save(false) }
    dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { save(true) }
}
