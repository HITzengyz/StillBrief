package com.focusinbox.app

import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.time.LocalDate

private fun View.share(h:Int=-2) { layoutParams=LinearLayout.LayoutParams(0,h,1f) }
private fun TextView.short() { maxLines=1; ellipsize=TextUtils.TruncateAt.END }

internal fun MainActivity.agendaTabs() {
    val tabs=row()
    val pair=row(tabs).apply {
        background=GradientDrawable().apply { setColor(palette.track); cornerRadius=dp(14).toFloat() }
        setPadding(dp(3),dp(3),dp(3),dp(3)); share()
    }
    for(budget in listOf(false,true)) {
        val selected=planner.budget==budget
        planButton(tr(if(budget) R.string.ag_budget else R.string.ag_schedule),pair) {
            if(!selected) { planner.budget=budget; planner.original=false; show(TODAY_PAGE,true) }
        }.apply {
            id=if(budget) R.id.ag_budget else R.id.ag_schedule
            share(dp(38)); isSelected=selected
            if(selected) background=GradientDrawable().apply { setColor(palette.surface); cornerRadius=dp(11).toFloat() }
            setTextColor(if(selected) accent else palette.secondary)
            UiStyle.text(this,if(selected) 600 else 500)
        }
    }
    if(!planner.budget) {
        val date=planner.date ?: dayOf()
        planButton("＋",tabs) {
            val b=Store(this).use { it.book(date) }
            val d=b.day(date)
            val start=(planner.firstMinute.toInt()/15+3).coerceIn(0,95)*15
            slotEditor(date,b,d,null,start to minOf(start+60,1440))
        }.apply { id=R.id.ag_add; contentDescription=tr(R.string.ag_new); textSize=23f }
        planButton("•••",tabs) { agendaTools(date) }.apply { id=R.id.ag_tools; contentDescription=tr(R.string.ag_tools) }
    } else planButton(tr(R.string.ag_tools),tabs) { agendaTools(planner.date ?: dayOf()) }
}

internal fun MainActivity.agendaPage(date:LocalDate,b:TimeBook,d:TaskDay,rev:Long,today:LocalDate) {
    val original=planner.original && d.baseline!=null
    val slots=if(original) d.baseline!! else d.slots
    val current=date==today
    val now=System.currentTimeMillis()
    val event=slots.firstOrNull { it.contains(((now-date.zero())/60000).toInt()) }
    val editingDay=date==today && !original
    val active=b.current
    val live=active?.let { b.project(it.project) }
    val planSeconds=slots.sumOf { it.minutes }*60L
    val ledger=group().apply { setPadding(dp(10),dp(4),dp(10),dp(4)) }
    val note=row(ledger)
    label(d.focus.ifBlank { tr(R.string.task_first) },15f,true,note).apply {
        short(); share(); setPadding(dp(5),dp(10),0,dp(10))
        setTextColor(if(d.focus.isBlank()) palette.secondary else ink)
        setCompoundDrawablesRelativeWithIntrinsicBounds(UiSymbols.drawable(context,"edit",accent,16),null,null,null)
        compoundDrawablePadding=dp(7); ripple(this); setOnClickListener { dayNotes(date,d) }
    }
    if(current && !original) d.shiftAfterOverrun(date,now)?.let { shift ->
        quietAction(tr(R.string.shift_preview,shift.delay),ledger) { previewShift(date,d,shift) }.id=R.id.shift_preview
    }
    val ideas=Store(this).use { it.pendingIdeas() }
    if(ideas.isNotEmpty()) quietAction(tr(R.string.idea_count,ideas.size),ledger) {
        pendingPlans(ideas)
    }.id=R.id.idea_queue
    val canvas=AgendaTimeline(this,date,b,d,original)
    if(original) planButton(tr(R.string.ag_return),note) { planner.original=false; show(TODAY_PAGE) }
    else if(current) planButton(tr(R.string.ag_now),note) { canvas.jump() }.apply { contentDescription=tr(R.string.ag_jump) }
    val hasBar=editingDay && (live!=null || event!=null && b.project(event.project)?.hidden==false)
    if(hasBar) {
        val bar=row(ledger).apply {
            setPadding(dp(8),0,dp(4),0)
            background=GradientDrawable().apply { setColor(palette.selected); cornerRadius=dp(12).toFloat() }
        }
        val title=label(if(live!=null) active.label.ifBlank { live.title(this) } else event!!.display(this,b),14f,true,bar)
        title.short(); title.share()
        if(live==null) {
            label(event!!.range(),12f,parent=bar)
            planButton(tr(R.string.task_start),bar) {
                if(!TimerEngine.task(this,TaskAction.START,event.project,null,event.title,DatedSlot(date,event))) toast(tr(R.string.task_stale))
                show(TODAY_PAGE,true)
            }
        } else {
            val paused=active.running==null
            planButton(tr(if(paused) R.string.quick_resume else R.string.task_pause),bar) {
                taskAction(if(paused) TaskAction.RESUME else TaskAction.PAUSE,live.id,active.id)
            }
            planButton(tr(R.string.task_finish),bar) { finishOptions(live,active) }
        }
    }
    if(current) Store(this).use { it.value("latestTaskNote") }?.let { workNote(ledger,it,TODAY_PAGE) }
    divider(ledger,0)
    val totals=row(ledger)
    fun heading(text:String)=label(text,13f,true,totals).apply { gravity=Gravity.CENTER; share(); short() }
    heading(tr(if(original) R.string.ag_original else R.string.task_planned)+"   "+plannerDuration(planSeconds)).setTextColor(accent)
    totals.addView(View(this).apply { setBackgroundColor(palette.outline) },LinearLayout.LayoutParams(dp(1),dp(14)))
    val actual=heading("")
    val axisHeight=(resources.configuration.screenHeightDp-528-(if(hasBar) 48 else 0)).coerceIn(260,510)
    ledger.addView(canvas,LinearLayout.LayoutParams(-1,dp(axisHeight)))
    divider(ledger,0)
    val foot=row(ledger)
    val comparison=label("",13f,parent=foot).apply { share(); setPadding(dp(5),0,0,0) }
    if(date<=today) planButton(tr(R.string.task_add_record),foot) { recordEditor(date,b,null) }
    if(!original && slots.isEmpty()) {
        comparison.text=tr(R.string.ag_hint)
        comparison.textSize=12f
    }
    entry(group(),R.string.task_review,d.review.ifBlank { tr(R.string.task_review_input) },"edit") { dayNotes(date,d) }
    val updates=mutableListOf<(Long)->Unit>()
    if(current) plannerFocusLine(updates)
    if(slots.isNotEmpty() || d.logs.isNotEmpty()) {
        val records=group()
        for(s in slots) {
            val line=settingLine(records)
            label(s.display(this,b)+(if(s.fixed) " · "+tr(R.string.shift_anchor) else ""),14f,true,line).apply { short(); share() }
            label(s.range(),13f,parent=line).setTextColor(accent)
            if(!original) { ripple(line); line.setOnClickListener { slotActions(date,b,d,s) } }
        }
        for(log in d.logs) {
            val project=b.project(log.project) ?: continue
            val line=settingLine(records,"focus")
            label(log.label.ifEmpty { project.title(this) },14f,parent=line).apply { short(); share() }
            label(planTime(log.start)+"–"+(log.end?.let(::planTime) ?: "…"),13f,parent=line)
            ripple(line)
            line.setOnClickListener { if(log.end==null) finishOptions(project,log) else recordEditor(date,b,log) }
        }
    }
    fun refresh() {
        val used=d.logs.sumOf { it.elapsed(System.currentTimeMillis()) }
        val value=tr(R.string.task_actual)+"   "+plannerDuration(used)
        if(actual.text!=value) actual.text=value
        if(slots.isNotEmpty()) comparison.text=when {
            planSeconds==used -> tr(R.string.ag_equal)
            used>planSeconds -> tr(R.string.ag_compare,plannerDuration(used-planSeconds))
            else -> tr(R.string.ag_less,plannerDuration(planSeconds-used))
        }
        updates.forEach { it(System.currentTimeMillis()) }
        canvas.invalidate()
    }
    planner.tick={ if(plannerRevision.get()!=rev || dayOf()!=today) show(TODAY_PAGE) else refresh() }
    refresh()
}
