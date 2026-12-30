package com.focusinbox.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.*
import java.time.LocalDate
import kotlin.math.*

internal enum class Pull { CREATE, MOVE, TOP, BOTTOM }
internal fun pullRange(mode:Pull,old:Slot?,origin:Int,at:Int):Pair<Int,Int> {
    val point=(at/15f).roundToInt().coerceIn(0,96)*15
    val first=(origin/15f).roundToInt().coerceIn(0,95)*15
    if(mode==Pull.CREATE || old==null) return min(first,point) to if(first==point) first+15 else max(first,point)
    return when(mode) {
        Pull.TOP -> min(point,(old.until-1)/15*15) to old.until
        Pull.BOTTOM -> old.from to max(point,(old.from/15+1)*15)
        else -> {
            val start=(old.from+((at-origin)/15f).roundToInt()*15).coerceIn(0,1440-old.minutes)
            start to start+old.minutes
        }
    }
}

internal class AgendaTimeline(private val host:MainActivity,private val date:LocalDate,
    private val book:TimeBook,private val day:TaskDay,private val original:Boolean):View(host) {
    private val ui=host.planner
    private val palette=host.palette
    private val dp=resources.displayMetrics.density
    private val brush=TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val plans=if(original) day.baseline ?: day.slots else day.slots
    private val zero=date.zero()
    private val middle get()=width/2f
    private val gap=23*dp
    private val scale get()=ui.hourHeight*dp/60f
    private val inset=12*dp
    private val slop=ViewConfiguration.get(host).scaledTouchSlop
    private val tap=GestureDetector(host,object:GestureDetector.SimpleOnGestureListener(){
        override fun onDown(e:MotionEvent)=true
        override fun onLongPress(e:MotionEvent) {
            if(scrolling || pinching || abs(e.x-middle)<gap) return
            left=e.x<middle
            if(original && left) return
            origin=minute(e.y)
            val hit=if(left) plans.firstOrNull { it.contains(origin) } else null
            if(!left && recordAt(origin)!=null) return
            old=hit
            action=when {
                hit==null -> Pull.CREATE
                origin-hit.from<min(hit.minutes/3f,16*dp/scale) -> Pull.TOP
                hit.until-origin<=min(hit.minutes/3f,16*dp/scale) -> Pull.BOTTOM
                else -> Pull.MOVE
            }
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            range=hit?.let { it.from to it.until } ?: pullRange(Pull.CREATE,null,origin,origin)
            finger=e.y
            invalidate()
        }
        override fun onSingleTapUp(e:MotionEvent):Boolean {
            if(scrolling || pinching || action!=null || abs(e.x-middle)<gap) return false
            val m=minute(e.y)
            val from=m/15*15
            if(e.x<middle && !original) {
                val item=plans.find { it.contains(m) }
                if(item!=null) host.slotActions(date,book,day,item)
                else host.slotEditor(date,book,day,null,from to minOf(1440,from+60,plans.firstOrNull { it.from>from }?.from ?: 1440))
            } else if(e.x>middle) {
                val record=recordAt(m)
                if(record==null) host.logRange(date,book,from to minOf(from+30,1440))
                else if(record.end==null) book.project(record.project)?.let { host.finishOptions(it,record) }
                else host.recordEditor(date,book,record)
            }
            performClick()
            return true
        }
    })
    private var initialSpan=0f
    private var initialHeight=0f
    private var pinchMinute=0f
    private fun zoom(e:MotionEvent) {
        val span=hypot(e.getX(1)-e.getX(0),e.getY(1)-e.getY(0))
        val center=(e.getY(0)+e.getY(1))*.5f
        if(e.actionMasked==MotionEvent.ACTION_POINTER_DOWN) {
            initialSpan=max(span,slop.toFloat())
            initialHeight=ui.hourHeight
            pinchMinute=(center-inset)/scale+ui.firstMinute
        } else if(e.actionMasked==MotionEvent.ACTION_MOVE && initialSpan>0) {
            ui.hourHeight=(initialHeight*span/initialSpan).coerceIn(32f,180f)
            moveTo(pinchMinute-(center-inset)/scale)
        }
    }
    private var origin=0
    private var old:Slot?=null
    private var action:Pull?=null
    private var range:Pair<Int,Int>?=null
    private var left=true
    private var scrolling=false
    private var pinching=false
    private var finger=0f
    private var down=0f
    private var lastPulse=0L
    private fun nowMinute()=((System.currentTimeMillis()-zero)/60000L).toInt()
    private fun minute(y:Float)=((y-inset)/scale+ui.firstMinute).roundToInt().coerceIn(0,1439)
    private fun y(minute:Float)=(minute-ui.firstMinute)*scale+inset
    private fun moveTo(value:Float) {
        ui.firstMinute=value.coerceIn(0f,max(0f,1440-(height-2*inset)/scale))
        invalidate()
    }
    private fun recordAt(m:Int):TaskLog?=day.logs.findLast { log ->
        log.stretches(System.currentTimeMillis()).any { it.start<zero+(m+1)*60000L && it.end>zero+m*60000L }
    }
    fun jump()=moveTo((nowMinute()-65).toFloat())
    init {
        id=R.id.ag_timeline
        contentDescription=host.tr(R.string.ag_hint)
        isClickable=true
        if(ui.viewDate!=date) {
            ui.viewDate=date
            val first=(plans.firstOrNull()?.from ?: 540)-45
            ui.firstMinute=if(nowMinute() in 0..1439) (nowMinute()-65).toFloat() else first.toFloat()
        }
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) { moveTo(ui.firstMinute) }
    override fun performClick():Boolean { super.performClick(); return true }
    private fun updateDrag() {
        val next=pullRange(action ?: return,old,origin,minute(finger))
        if(next!=range) {
            range=next
            val t=android.os.SystemClock.uptimeMillis()
            if(t-lastPulse>35) { performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); lastPulse=t }
            invalidate()
        }
    }
    private val autoScroll=object:Runnable {
        override fun run() {
            if(action==null) return
            val dy=when { finger<22*dp -> -1.8f; finger>height-22*dp -> 1.8f; else -> return }
            val prev=ui.firstMinute
            moveTo(prev+dy); updateDrag()
            if(prev!=ui.firstMinute) postOnAnimation(this)
        }
    }
    override fun onDetachedFromWindow() {
        removeCallbacks(autoScroll)
        val cancel=MotionEvent.obtain(0,0,MotionEvent.ACTION_CANCEL,0f,0f,0)
        tap.onTouchEvent(cancel)
        cancel.recycle()
        super.onDetachedFromWindow()
    }
    override fun onTouchEvent(e:MotionEvent):Boolean {
        if(e.actionMasked==MotionEvent.ACTION_DOWN) {
            parent.requestDisallowInterceptTouchEvent(true)
            pinching=false; scrolling=false; action=null; range=null; old=null
            down=e.y; finger=e.y
        }
        if(e.pointerCount>1) { pinching=true; action=null; range=null; invalidate() }
        if(e.pointerCount==2) zoom(e)
        tap.onTouchEvent(e)
        when(e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if(!pinching) {
                if(action!=null) {
                    finger=e.y; updateDrag()
                    removeCallbacks(autoScroll); postOnAnimation(autoScroll)
                } else if(scrolling || abs(e.y-down)>slop) {
                    scrolling=true
                    val desired=ui.firstMinute+(finger-e.y)/scale
                    val before=ui.firstMinute
                    moveTo(desired); finger=e.y
                    if(before==ui.firstMinute && desired!=before) parent.requestDisallowInterceptTouchEvent(false)
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                removeCallbacks(autoScroll)
                parent.requestDisallowInterceptTouchEvent(false)
                val done=range
                val prior=old
                action=null; range=null; old=null; invalidate()
                if(done!=null && e.actionMasked==MotionEvent.ACTION_UP && !pinching) {
                    if(!left) host.logRange(date,book,done)
                    else if(prior==null) host.pickSlot(date,book,day,done)
                    else if(done.first!=prior.from || done.second!=prior.until)
                        host.commitSlots(date,day,day.slots-prior+prior.copy(from=done.first,until=done.second))
                }
            }
        }
        return true
    }

    private fun text(c:Canvas,s:String,x:Float,base:Float,size:Float,color:Int,bold:Boolean=false,
                     center:Boolean=false,limit:Float=0f) {
        brush.color=color; brush.textSize=size*dp
        brush.typeface=if(bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        brush.textAlign=if(center) Paint.Align.CENTER else Paint.Align.LEFT
        val title=if(limit>0) TextUtils.ellipsize(s,brush,limit,TextUtils.TruncateAt.END).toString() else s
        c.drawText(title,x,base,brush)
    }
    private fun block(c:Canvas,from:Float,until:Float,plan:Boolean,project:String,title:String,preview:Boolean=false) {
        val top=y(from)+1.3f*dp
        val end=max(top+3*dp,y(until)-1.3f*dp)
        if(end<0 || top>height) return
        val l=if(plan) 0f else middle+gap
        val r=if(plan) middle-gap else width.toFloat()
        val p=book.project(project)
        val tint=if(p==null) palette.accent else projectColors[p.color] or 0xff000000.toInt()
        val h=(end-top)/dp
        brush.color=(tint and 0xffffff) or (if(preview) 0x59000000 else if(plan) 0x23000000 else 0x3d000000)
        c.drawRoundRect(l,top,r,end,9*dp,9*dp,brush)
        brush.color=tint
        if(h>=9) c.drawRoundRect(l+3*dp,top+3*dp,l+6*dp,end-3*dp,3*dp,3*dp,brush)
        if(h>13) {
            val content=title.ifBlank { p?.title(host) ?: host.tr(if(plan) R.string.ag_new else R.string.task_add_record) }
            val center=if(h<36) (top+end)*.5f else top+16*dp
            text(c,content,l+11*dp,center+4*dp,if(h<22) 11f else 13.5f,palette.text,true,limit=r-l-15*dp)
            if(h>=38) text(c,slotTime(from.toInt())+"–"+slotTime(until.toInt()),l+11*dp,top+34*dp,10.8f,palette.secondary,limit=r-l-14*dp)
        }
        if(preview || plan && h>38) {
            brush.color=tint
            for(cy in listOf(top+2*dp,end-3*dp))
                c.drawRoundRect((l+r)/2-8*dp,cy,(l+r)/2+8*dp,cy+1.5f*dp,dp,dp,brush)
        }
    }
    override fun onDraw(c:Canvas) {
        super.onDraw(c)
        val now=System.currentTimeMillis()
        brush.strokeWidth=dp*.65f
        for(h in 0..24) {
            val cy=y(h*60f)
            if(cy < -10*dp || cy>height+10*dp) continue
            brush.color=palette.outline
            c.drawLine(0f,cy,middle-gap,cy,brush); c.drawLine(middle+gap,cy,width.toFloat(),cy,brush)
            text(c,slotTime(h*60),middle,cy+4*dp,10.8f,palette.secondary,center=true)
        }
        val cy=y((now-zero)/60000f)
        if(date==dayOf(now)) {
            brush.color=palette.accent; brush.strokeWidth=dp*1.15f
            val m=nowMinute()
            val inPlan=plans.any { it.contains(m) }
            val inLog=recordAt(m)!=null
            c.drawLine(if(inPlan) middle-gap-3*dp else 0f,cy,if(inLog) middle+gap+3*dp else width.toFloat(),cy,brush)
            if(inPlan) c.drawCircle(middle-gap-4*dp,cy,2.5f*dp,brush)
            if(inLog) c.drawCircle(middle+gap+4*dp,cy,2.5f*dp,brush)
        }
        for(s in plans) if(s!=old) block(c,s.from.toFloat(),s.until.toFloat(),true,s.project,s.title)
        for(log in day.logs) for(part in log.stretches(now)) {
            block(c,(part.start-zero)/60000f,((part.end-zero)/60000f).coerceAtMost(1440f),false,log.project,log.label)
        }
        if(cy in 0f..height.toFloat() && date==dayOf(now)) {
            brush.color=palette.accent
            c.drawRoundRect(middle-gap,cy-9*dp,middle+gap,cy+9*dp,10*dp,10*dp,brush)
            text(c,planTime(now),middle,cy+4*dp,11f,palette.onAccent,true,true)
        }
        range?.let { (a,z) ->
            block(c,a.toFloat(),z.toFloat(),left,old?.project.orEmpty(),old?.title.orEmpty(),true)
            val y=(finger-46*dp).coerceIn(15*dp,height-16*dp)
            val x=if(left) width*.73f else width*.27f
            brush.color=palette.accent
            c.drawRoundRect(x-73*dp,y-14*dp,x+73*dp,y+14*dp,14*dp,14*dp,brush)
            text(c,host.tr(R.string.ag_drag,slotTime(a)+"–"+slotTime(z),plannerDuration((z-a)*60L)),x,y+4*dp,11.5f,palette.onAccent,true,true)
        }
    }
}
