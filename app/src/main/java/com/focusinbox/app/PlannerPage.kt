package com.focusinbox.app

import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.*
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.sin

internal const val TODAY_PAGE = -1
internal val projectColors=intArrayOf(0x5178db,0x9481e2,0x299f90,0xec9149,0x609bc2,0xd26b91,0x948265,0x4b9e59)
internal class PlannerScreen {
    var budget=false
    var original=false
    var viewDate:LocalDate?=null
    var firstMinute=480f
    var hourHeight=72f
    var date: LocalDate? = null
    var week = false
    var tick: (() -> Unit)? = null
}

internal fun Project.title(c: Context): String {
    val index=Project.defaults.indexOfFirst { it.id==id && it.name==name }
    return if(index<0) name else c.getString(intArrayOf(R.string.task_default_work,R.string.task_default_study,
        R.string.task_default_gym,R.string.task_default_paint,R.string.task_default_rest)[index])
}

internal fun plannerDuration(s: Long): String = when {
    s in 1..59 -> s.toString()+"s"
    s<3600 -> (s/60).toString()+"m"
    else -> (s/3600).toString()+"h"+if(s/60%60==0L) "" else " "+(s/60%60)+"m"
}
internal fun planTime(at: Long): String = DateTimeFormatter.ofPattern("HH:mm",Locale.ROOT)
    .withZone(plannerZone).format(Instant.ofEpochMilli(at))

private fun View.fillRow(weight: Float=1f) { layoutParams=LinearLayout.LayoutParams(0,-2,weight) }

internal fun MainActivity.taskAction(a: TaskAction,project: String,expected: String?) {
    if(!TimerEngine.task(this,a,project,expected)) toast(tr(R.string.task_stale))
    else if(a==TaskAction.START && Store(this).use { it.taskOwned() } && !notificationAccess())
        toast(tr(R.string.task_no_access))
    show(TODAY_PAGE,resetScroll=a==TaskAction.START)
}

internal fun MainActivity.activeTaskStrip() {
    val rev=plannerRevision.get()
    val book=Store(this).use { if(it.hasTask()) it.book() else TimeBook() }
    val l=book.current
    val p=l?.let { book.project(it.project) }
    val strip=if(p!=null) quietAction("",icon="chevron") { planner.date=null; planner.week=false; show(TODAY_PAGE) }.apply {
        gravity=Gravity.CENTER
        setPadding(dp(8),0,dp(8),0)
        maxLines=1
        ellipsize=TextUtils.TruncateAt.END
        UiStyle.text(this,500,true)
    } else null
    planner.tick={
        if(rev!=plannerRevision.get()) show(0)
        else if(l!=null && p!=null) strip?.text=p.title(this)+"   ·   "+
            book.day(dayOf(l.start)).time(p,book.projects,System.currentTimeMillis())+
            if(l.running==null) "   "+tr(R.string.task_paused) else ""
    }
    if(rev==plannerRevision.get()) planner.tick?.invoke()
}

/** The layered hills echo Shixu's night sky without a bitmap or a second UI runtime. */
private class NightHills: Drawable() {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip=Path()
    private val hills=List(3) { Path() }
    private val layers=intArrayOf(0x3956a4ee,0x624784d1,0x94204889.toInt())
    private lateinit var gradient: LinearGradient
    override fun onBoundsChange(b: Rect) {
        val w=b.width().toFloat(); val h=b.height().toFloat()
        if(w<=0 || h<=0) return
        clip.reset()
        clip.addRoundRect(RectF(b),w*0.056f,w*0.056f,Path.Direction.CW)
        gradient=LinearGradient(0f,0f,w,h,0xff132647.toInt(),0xff255ca8.toInt(),Shader.TileMode.CLAMP)
        hills.forEachIndexed { i,path ->
            path.reset(); path.moveTo(0f,h)
            for(n in 0..100) {
                val x=n/100f
                val y=.87f+.09f*i-.35f*x+.08f*sin(13*x+i*1.5f)+.018f*sin(48*x+i.toFloat())
                path.lineTo(w*x,y*h)
            }
            path.lineTo(w,h); path.close()
        }
    }
    override fun draw(c: Canvas) {
        if(bounds.isEmpty) return
        c.save(); c.clipPath(clip)
        paint.shader=gradient; paint.alpha=255; c.drawRect(bounds,paint); paint.shader=null
        paint.color=0x66ffffff
        repeat(28) { c.drawCircle(bounds.width()*(.55f+(it*37+it*it*11)%45/100f),bounds.height()*(.04f+(it*17+it*it*7)%47/100f),
            bounds.width()*(.0008f+it%3*.0005f),paint) }
        hills.forEachIndexed { i,path -> paint.color=layers[i]; c.drawPath(path,paint) }
        c.restore()
    }
    override fun setAlpha(alpha: Int) { paint.alpha=alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter=filter }
    @Deprecated("Drawable opacity") override fun getOpacity()=PixelFormat.TRANSLUCENT
}

internal fun MainActivity.planButton(text: String,parent: LinearLayout,action: ()->Unit) =
    quietAction(text,parent,"",action=action).apply {
        setCompoundDrawables(null,null,null,null)
        minWidth=0; minimumWidth=0; textSize=14f
        gravity=Gravity.CENTER; setPadding(dp(9),0,dp(9),0)
        layoutParams=LinearLayout.LayoutParams(-2,dp(48))
    }

internal fun MainActivity.plannerPage() {
    val today=dayOf()
    val k=planner.date ?: today
    val week=planner.week
    val rev=plannerRevision.get()
    val b=Store(this).use { it.book(k) }
    val d=b.day(k)
    val live=b.current
    val p=live?.let { b.project(it.project) }
    val currentDay=k==today
    val showLive=live!=null && p!=null && currentDay && !week
    val now=System.currentTimeMillis()
    val updates=mutableListOf<(Long)->Unit>()
    fun open(date: LocalDate,weekly: Boolean=week) {
        planner.date=date.takeUnless { it==dayOf() }
        planner.week=weekly
        planner.original=false
        show(TODAY_PAGE,resetScroll=true)
    }
    planButton(tr(if(week) R.string.task_day else R.string.task_week),headerActions) { open(k,!week) }
    planButton(tr(R.string.task_items),headerActions) { projectList(b) }
    val dates=row()
    fun arrow(next: Boolean) {
        dates.addView(ImageButton(this).apply {
            setImageDrawable(UiSymbols.drawable(context,"chevron",palette.secondary,20))
            if(!next) rotation=180f
            contentDescription=tr(if(next) R.string.task_next else R.string.task_prev)
            ripple(this)
            setOnClickListener { open(k.plusDays((if(next) 1L else -1L)*(if(week) 7 else 1))) }
        },LinearLayout.LayoutParams(dp(46),dp(46)))
    }
    arrow(false)
    val fmt=DateTimeFormatter.ofPattern(if(settings.language==UiLanguage.CHINESE) "M月d日 E" else "EEE, MMM d",Locale.forLanguageTag(settings.language.tag))
    val short=DateTimeFormatter.ofPattern("MM/dd",Locale.ROOT)
    planButton(if(week) k.monday().format(short)+" – "+k.monday().plusDays(6).format(short) else k.format(fmt),dates) {
        open(today)
    }.apply { fillRow(); setTextColor(ink) }
    arrow(true)

    if(!week) {
        agendaTabs()
        if(!planner.budget) {
            agendaPage(k,b,d,rev,today)
            return
        }
    }
    val hero=card().apply {
        background=NightHills()
        (layoutParams as LinearLayout.LayoutParams).topMargin=0
        setPadding(dp(20),dp(14),dp(20),dp(16))
    }
    fun heroLabel(size: Float)=label("",size,size>20,hero).apply {
        setTextColor(if(size>20) Color.WHITE else 0xffd6e9ff.toInt())
        setPadding(0,dp(2),0,dp(2))
        UiStyle.text(this,if(size>20) 600 else 500,true)
    }
    val title=heroLabel(14f)
    val value=heroLabel(35f)
    val detail=heroLabel(13f)
    if(showLive) {
        val day=b.day(dayOf(live.start))
        title.text=p.title(this)+"   ·   "+tr(if(live.running==null) R.string.task_paused else R.string.task_counting)
        updates.add { at ->
            value.text=day.time(p,b.projects,at)
            val planned=day.allowance(p,b.projects,at)
            detail.text=tr(R.string.task_elapsed,plannerDuration(day.spent(p.id,at)))+
                if(planned>0) "   /   "+plannerDuration(planned) else ""
        }
        val bar=row(hero)
        fun control(id: Int,a: TaskAction) {
            button(tr(id),bar) { taskAction(a,p.id,live.id) }.apply {
                layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply { topMargin=dp(12); if(bar.childCount>1) marginStart=dp(6) }
                background=GradientDrawable().apply { setColor(if(a==TaskAction.DONE) 0xffebf5ff.toInt() else 0x27ffffff); cornerRadius=dp(13).toFloat() }
                setTextColor(if(a==TaskAction.DONE) 0xff154687.toInt() else Color.WHITE)
                textSize=14f; minWidth=0; minimumHeight=dp(46); setPadding(dp(3),dp(4),dp(3),dp(4))
            }
        }
        if(live.running==null) control(R.string.quick_resume,TaskAction.RESUME) else control(R.string.task_pause,TaskAction.PAUSE)
        control(R.string.task_finish,TaskAction.STOP)
        if(p.kind=="work") control(R.string.task_reward,TaskAction.DONE)
        title.setOnClickListener { finishOptions(p,live) }
    } else {
        val free=b.visible.find { it.kind=="rest" }
        title.text=tr(when { week -> R.string.task_week_sum; free!=null -> R.string.task_free; else -> R.string.task_spent })
        updates.add { at ->
            val bonus=d.reward(b.projects,at)
            val total=d.logs.sumOf { it.elapsed(at) }
            val amount=when {
                week -> (0L..6).sumOf { n -> b.days[k.monday().plusDays(n)]?.logs?.sumOf { it.elapsed(at) } ?: 0L }
                free!=null -> (d.allowance(free,b.projects,at)-d.spent(free.id,at)).coerceAtLeast(0L)
                else -> total
            }
            value.text=plannerDuration(amount)
            detail.text=if(week) tr(R.string.task_week_goals)+"   "+b.visible.count { it.target>0 && b.weekly(k,it,at)>=it.target }+
                " / "+b.visible.count { it.target>0 }
            else if(bonus>0) tr(R.string.task_bonus,plannerDuration(bonus)) else tr(R.string.task_total,plannerDuration(total))
        }
    }

    if(week) {
        val goals=group(R.string.task_week_goals)
        if(b.visible.none { it.target>0 }) planButton(tr(R.string.task_no_goals),goals) { projectList(b) }
        b.visible.filter { it.target>0 }.forEach { project ->
            val line=settingLine(goals)
            val col=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
            line.addView(col,LinearLayout.LayoutParams(0,-2,1f))
            label(project.title(this),15f,true,col)
            val status=label("",13f,parent=col)
            val count=label("",14f,true,line)
            updates.add { at ->
                val n=b.weekly(k,project,at)
                val unit=tr(if(project.unit=="days") R.string.task_days else R.string.task_minutes)
                status.text=if(n>=project.target) tr(R.string.task_reached) else tr(R.string.task_left,project.target-n,unit)
                count.text="$n / "+project.target+" "+unit
                count.setTextColor(if(n>=project.target) palette.success else accent)
            }
            ripple(line); line.setOnClickListener { editProject(b,project) }
        }
        val weekRows=group()
        for(n in 0L..6) {
            val date=k.monday().plusDays(n)
            val line=settingLine(weekRows)
            label(date.format(fmt),15f,date==today,line).fillRow()
            val amount=label("",14f,parent=line)
            updates.add { at -> amount.text=plannerDuration(b.days[date]?.logs?.sumOf { it.elapsed(at) } ?: 0L) }
            ripple(line); line.setOnClickListener { open(date,false) }
        }
    } else {
        if(currentDay) plannerFocusLine(updates)
        val note=group()
        entry(note,R.string.task_first,d.focus.ifBlank { tr(R.string.task_focus_input) }, "edit") { dayNotes(k,d) }
        val list=group()
        val header=row(list)
        label(tr(R.string.task_plan),13f,true,header).fillRow()
        planButton(tr(R.string.task_planned),header) { budgets(k,b,d) }.apply { layoutParams=LinearLayout.LayoutParams(dp(56),dp(46)) }
        label(tr(R.string.task_actual),13f,true,header).apply { gravity=Gravity.CENTER; layoutParams=LinearLayout.LayoutParams(dp(58),-2) }
        if(currentDay) planButton("+",header) { editProject(b,null) }.apply {
            contentDescription=tr(R.string.task_new); textSize=21f; layoutParams=LinearLayout.LayoutParams(dp(46),dp(46))
        }
        val colors=projectColors
        for(project in b.projects.filter { !it.hidden || d.logs.any { l -> l.project==it.id } }) {
            val line=settingLine(list)
            val on=live?.project==project.id && currentDay
            val name=label(project.title(this),15f,on,line).apply {
                fillRow(); maxLines=2; ellipsize=TextUtils.TruncateAt.END
                setCompoundDrawablesRelative(GradientDrawable().apply {
                    cornerRadius=dp(3).toFloat(); setColor(colors[project.color] or Color.BLACK); setBounds(0,0,dp(4),dp(18))
                },null,null,null)
                compoundDrawablePadding=dp(8)
            }
            if(!project.hidden) { ripple(name); name.setOnClickListener { editProject(b,project) } }
            val budget=label("",13f,parent=line).apply {
                layoutParams=LinearLayout.LayoutParams(dp(56),dp(50)); gravity=Gravity.CENTER
                setTextColor(accent); ripple(this); setOnClickListener { budgets(k,b,d) }
            }
            val actual=label("",13f,true,line).apply {
                layoutParams=LinearLayout.LayoutParams(dp(58),-2); gravity=Gravity.CENTER; setTextColor(ink)
            }
            updates.add { at ->
                val target=d.allowance(project,b.projects,at)
                budget.text=if(target==0L) "—" else plannerDuration(target)
                actual.text=plannerDuration(d.spent(project.id,at))
            }
            if(currentDay) {
                val paused=on && live?.running==null
                val action=when { !on -> TaskAction.START; paused -> TaskAction.RESUME; else -> TaskAction.PAUSE }
                line.addView(ImageButton(this).apply {
                    contentDescription=tr(when(action) { TaskAction.START -> R.string.task_start; TaskAction.RESUME -> R.string.quick_resume; else -> R.string.task_pause })+" "+project.title(this@plannerPage)
                    setImageDrawable(UiSymbols.drawable(context,if(on && !paused) "pauseTask" else "playTask",accent,27))
                    ripple(this); UiMotion.press(this)
                    visibility=if(project.hidden) View.INVISIBLE else View.VISIBLE
                    setOnClickListener { taskAction(action,project.id,live?.id) }
                },LinearLayout.LayoutParams(dp(46),dp(50)))
            }
        }
        val heading=row()
        groupCaption(tr(R.string.task_record),heading).fillRow()
        if(k<=today) planButton(tr(R.string.task_add_record),heading) { recordEditor(k,b,null) }
        if(d.logs.isNotEmpty()) {
            val logs=group()
            for(log in d.logs.asReversed()) {
                val line=settingLine(logs)
                val project=b.project(log.project) ?: continue
                label(project.title(this),14f,parent=line).fillRow()
                label(planTime(log.start)+" – "+(log.end?.let(::planTime) ?: "…"),13f,parent=line)
                val duration=label("",13f,true,line).apply { setPadding(dp(12),0,0,0); setTextColor(if(log.done) palette.success else accent) }
                updates.add { duration.text=taskClock(log.elapsed(it)) }
                ripple(line)
                line.setOnClickListener { if(log.end==null) finishOptions(project,log) else recordEditor(k,b,log) }
            }
        }
        entry(group(),R.string.task_review,d.review.ifBlank { tr(R.string.task_review_input) },"edit") { dayNotes(k,d) }
    }
    planner.tick={
        if(rev!=plannerRevision.get() || today!=dayOf()) show(TODAY_PAGE)
        else { val at=System.currentTimeMillis(); updates.forEach { it(at) } }
    }
    updates.forEach { it(now) }
}

internal fun MainActivity.plannerFocusLine(updates: MutableList<(Long)->Unit>) {
    val line=settingLine(group(),"focus")
    val status=label("",14f,parent=line).apply { fillRow() }
    val action=planButton("",line) {
        if(Store(this).use { it.timer().state=="IDLE" }) TimerEngine.startLoop(this)
        show(0)
    }
    val follow=Store(this).use { it.followTasks() }
    val owned=Store(this).use { it.taskOwned() }
    fun refresh() {
        val t=Store(this).use { db ->
            val current=db.timer()
            if(current.due(System.currentTimeMillis())) {
                TimerEngine.finish(this,current.token)
                db.timer()
            } else current
        }
        val hint=when(t.state) {
            "RUNNING" -> tr(R.string.task_now,DateTimeFormatter.ofPattern("HH:mm").withZone(java.time.ZoneId.systemDefault()).format(Instant.ofEpochMilli(t.end)))
            "PAUSED" -> tr(R.string.task_paused)
            else -> tr(R.string.task_idle)
        }
        val mode=tr(if(owned || (follow && t.state=="IDLE")) R.string.task_link else R.string.task_independent)
        val text=mode+" · "+hint
        if(status.text!=text) status.text=text
        val caption=tr(if(t.state=="IDLE") R.string.task_loop else R.string.task_open)
        if(action.text.toString()!=caption) action.text=caption
    }
    updates.add { refresh() }
    ripple(status); status.setOnClickListener { show(0) }
}
