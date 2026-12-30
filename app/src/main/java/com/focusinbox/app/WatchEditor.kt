package com.focusinbox.app

import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal const val WATCH_PAGE=12
internal data class WatchEditor(val match: NoticeMatch,val until: Int=0,val time: String="",val immediate: Boolean=false)

private fun FocusWatch.editor(): WatchEditor {
    if(expiresAt==0L) return WatchEditor(match,immediate=immediate)
    val time=Instant.ofEpochMilli(expiresAt).atZone(ZoneId.systemDefault()).toLocalTime()
    val day=time==LocalTime.MIDNIGHT
    return WatchEditor(match,if(day) 1 else 2,if(day) "" else time.format(DateTimeFormatter.ofPattern("HH:mm")),immediate)
}

internal fun watchDeadline(choice: Int,text: String,now: Long,zone: ZoneId=ZoneId.systemDefault()): Long? {
    val date=Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    if(choice==0) return 0L
    if(choice==1) return date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val parts=Regex("""([01]?\d|2[0-3])[:：]?([0-5]\d)""").matchEntire(text.trim())?.groupValues ?: return null
    val clock=LocalTime.of(parts[1].toInt(),parts[2].toInt())
    val end=date.atTime(clock).atZone(zone)
    return end.toInstant().toEpochMilli().takeIf { it>now && end.toLocalTime()==clock }
}

internal fun MainActivity.watchPage() {
    subpage(tr(R.string.watch_title))
    val current=Store(this).use { it.focusWatch() }
    val saved=draft.watch ?: current?.editor() ?: WatchEditor(NoticeMatch("","","",""))
    val apps=Store(this).use { it.apps() }.toMutableList()
    if(saved.match.pkg.isNotEmpty() && apps.none { it.first==saved.match.pkg })
        apps.add(saved.match.pkg to saved.match.app)
    apps.add(0,"" to tr(R.string.watch_all))
    val section=group(R.string.watch_target)
    var refresh: ()->Unit={}
    val source=picker(section,R.string.watch_source,apps.map { it.second },
        apps.indexOfFirst { it.first==saved.match.pkg },R.id.watch_source) { refresh() }
    divider(section,0)
    val (title,words)=matchFields(section,saved.match.title)
    words.setText(saved.match.keywords)
    (words.layoutParams as LinearLayout.LayoutParams).bottomMargin=dp(12)
    val controls=group()
    val (timer,target)=Store(this).use { it.timer() to it.focusTarget() }
    val duration=picker(controls,R.string.watch_until,
        listOf(tr(if(timer.state=="IDLE") R.string.watch_next else R.string.watch_round),
            tr(R.string.watch_day),tr(R.string.watch_custom)),saved.until,R.id.watch_until) { refresh() }
    val clockGroup=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    controls.addView(clockGroup,LinearLayout.LayoutParams(-1,-2))
    val clock=field(tr(R.string.watch_clock),saved.time,parent=clockGroup).apply {
        id=R.id.watch_clock; inputType=InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
        hint="18:00"; setHintTextColor(palette.secondary)
        (layoutParams as LinearLayout.LayoutParams).bottomMargin=dp(10)
    }
    val immediate=switchRow(controls,R.string.watch_immediate,saved.immediate,R.id.watch_immediate) { _,_ -> refresh() }
    val hint=label("",13f)
    if(!settings.enabled) label(tr(R.string.watch_activate_hint),13f).setTextColor(palette.waiting)
    val preview=previewRules(content,false)
    val rules=Store(this).use { it.messageRules() }
    fun editor(): WatchEditor {
        val (pkg,name)=apps[source.selectedItemPosition]
        return WatchEditor(NoticeMatch(pkg,name,title.text.toString().trim(),words.text.toString()),
            duration.selectedItemPosition,clock.text.toString(),immediate.isChecked)
    }
    captureForm={ draft.watch=editor() }
    if(current!=null) quietAction(tr(R.string.watch_stop),icon="",tint=palette.error) {
        Store(this).use { it.saveWatch(null) }
        captureForm=null; closePage()
    }.apply { id=R.id.watch_stop; setCompoundDrawables(null,null,null,null); setPadding(0,0,0,0) }
    val save=saveBar(R.string.watch_save) {
        val input=editor()
        val now=System.currentTimeMillis()
        val deadline=watchDeadline(input.until,input.time,now)
        if(deadline==null) {
            clock.error=tr(R.string.watch_error); clock.requestFocus()
            return@saveBar
        }
        val excluded=Store(this).use { it.filters().any { r -> r.kind=="app" && r.pkg==input.match.pkg } }
        if(excluded) { toast(tr(R.string.watch_invalid)); return@saveBar }
        TimerEngine.restore(this)
        Store(this).use { it.saveWatch(FocusWatch(input.match,now,deadline,input.immediate)) }
        captureForm=null; closePage()
    }
    refresh={
        val input=editor()
        clockGroup.visibility=if(input.until==2) View.VISIBLE else View.GONE
        hint.text=when {
            !input.immediate -> tr(R.string.watch_note)
            timer.state=="IDLE" -> tr(R.string.watch_plan_hint,targetName(target))
            target==DeliveryTarget.LOCAL -> tr(R.string.watch_local_hint)
            else -> tr(R.string.watch_notify_hint,targetName(target))
        }
        save.isEnabled=input.match.valid; save.alpha=if(save.isEnabled) 1f else 0.45f
        val now=System.currentTimeMillis()
        preview(input.match.valid) { n ->
            input.match.watchMatches(n) && applyFeedback(listOf(n.copy(at=now)),rules).isNotEmpty()
        }
    }
    title.onEdit { refresh() }; words.onEdit { refresh() }; refresh()
}
