package com.focusinbox.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout

internal const val PRESETS_PAGE=13

private fun MainActivity.presetDescription(plan: FocusPreset)=listOf(
    tr(R.string.minutes_value,plan.minutes),
    tr(if(plan.mode==FocusMode.LOOP) R.string.focus_mode_loop else R.string.focus_mode_single),
    tr(if(plan.target==DeliveryTarget.LOCAL) R.string.preset_local else R.string.preset_feishu)
).joinToString(" · ")+when {
    plan.startMinute>=0 -> "\n"+tr(R.string.limit_window,clockText(plan.startMinute),
        if(plan.startMinute>plan.limit.until) tr(R.string.limit_next_day,clockText(plan.limit.until)) else clockText(plan.limit.until))
    plan.limit.limited -> "\n"+plan.limit.description(this)
    else -> ""
}

internal fun MainActivity.presetsPage() {
    subpage(tr(R.string.preset_title))
    val (plans,active)=Store(this).use { it.presets() to (it.timer().state!="IDLE") }
    if(active) label(tr(R.string.preset_unavailable),13f)
    val list=group()
    plans.forEach { plan ->
        val line=settingLine(list)
        val text=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(0,dp(14),0,dp(14)) }
        line.addView(text,LinearLayout.LayoutParams(0,-2,1f))
        label(plan.title(this),16f,true,text).setPadding(0,0,0,0)
        label(presetDescription(plan),13f,parent=text).setPadding(0,dp(5),0,0)
        line.addView(ImageButton(this).apply {
            id=R.id.preset_edit
            contentDescription=tr(R.string.preset_edit)+" · "+plan.title(context)
            setImageDrawable(UiSymbols.drawable(context,"edit",palette.secondary,19))
            ripple(this); setOnClickListener { editPreset(plan) }
        },LinearLayout.LayoutParams(dp(48),dp(48)))
        if(!active) {
            val launch={ launchPreset(plan) }
            ripple(text); text.setOnClickListener { launch() }
            button(tr(R.string.preset_start),line,action=launch).apply {
                id=R.id.preset_start; minWidth=dp(60); minimumWidth=dp(60); minimumHeight=dp(48); textSize=14f
                setPadding(dp(12),0,dp(12),0)
                layoutParams=LinearLayout.LayoutParams(-2,dp(48)).apply { marginStart=dp(4) }
                contentDescription=tr(R.string.preset_start)+" · "+plan.title(this@presetsPage)+" · "+presetDescription(plan)
            }
        } else text.setOnClickListener { editPreset(plan) }
    }
    if(plans.isNotEmpty()) divider(list,0)
    quietAction(tr(R.string.preset_create),list,"plus") { editPreset(null) }.apply {
        id=R.id.preset_add; setPadding(0,0,0,0)
    }
    quietAction(tr(R.string.limit_daily_entry),list,"plus") { editPreset(null,daily=true) }.apply { setPadding(0,0,0,0) }
    widgetChoices(plans)
}

private fun MainActivity.launchPreset(plan: FocusPreset) {
    if(!FocusWidgets.ready(this,plan.target)) {
        when {
            !settings.enabled || !settings.hasKey -> { toast(tr(R.string.configure_required)); show(AI_PAGE) }
            plan.target==DeliveryTarget.LOCAL && LocalNotifier.status(this)!=LocalNoticeStatus.READY -> {
                toast(tr(R.string.preset_need_local)); show(5)
            }
            plan.target==DeliveryTarget.FEISHU && readCredential { Network.validUrl(settings.webhook,true) }!=true -> {
                toast(tr(R.string.preset_need_webhook)); show(DELIVERY_PAGE)
            }
            else -> { toast(tr(R.string.configure_required)); show(CHECK_PAGE) }
        }
        draft.returnTo=PRESETS_PAGE
        return
    }
    if(TimerEngine.startPreset(this,plan)) show(0) else { toast(tr(R.string.preset_busy)); show(PRESETS_PAGE) }
}

internal fun MainActivity.editPreset(original: FocusPreset?,daily: Boolean=false) {
    val body=formBody()
    val name=field(tr(R.string.preset_name),original?.title(this).orEmpty(),parent=body).apply {
        id=R.id.preset_name; hint=tr(R.string.preset_hint); setHintTextColor(palette.secondary)
        filters=arrayOf(android.text.InputFilter.LengthFilter(32))
    }
    val time=field(tr(R.string.preset_time),(original?.minutes ?: settings.minutes).toString(),parent=body).apply {
        id=R.id.preset_minutes; inputType=InputType.TYPE_CLASS_NUMBER; setSelectAllOnFocus(true)
        (layoutParams as LinearLayout.LayoutParams).bottomMargin=dp(12)
    }
    val choices=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    body.addView(choices,LinearLayout.LayoutParams(-1,-2))
    val mode=picker(choices,R.string.focus_mode_title,listOf(tr(R.string.focus_mode_single),tr(R.string.focus_mode_loop)),
        (original?.mode ?: if(daily) FocusMode.LOOP else settings.focusMode).ordinal,R.id.preset_mode)
    val bounds=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; choices.addView(this) }
    val readLimit=limitFields(bounds,original?.limit ?: (if(daily) FocusLimit(until=12*60) else FocusLimit()),
        true,original?.startMinute ?: if(daily) 9*60 else -1)
    fun showLimit(index: Int) { bounds.visibility=if(index==FocusMode.LOOP.ordinal) View.VISIBLE else View.GONE }
    showLimit(mode.selectedItemPosition)
    watchPicker(mode,mode.selectedItemPosition,::showLimit)
    val target=picker(choices,R.string.delivery_label,listOf(tr(R.string.preset_local),tr(R.string.preset_feishu)),
        (original?.target ?: settings.destination).ordinal,R.id.preset_target)
    val editor=formDialog(if(original==null) R.string.preset_create else R.string.preset_edit,body,R.string.preset_save) {
        val minutes=time.text.toString().toIntOrNull()
        val title=name.text.toString().trim()
        when {
            title.isEmpty() -> { name.error=tr(R.string.preset_no_name); name.requestFocus(); false }
            minutes==null || minutes !in 1..180 -> { time.error=tr(R.string.preset_invalid_time); time.requestFocus(); false }
            else -> {
                val selected=FocusMode.entries[mode.selectedItemPosition]
                val limit=if(selected==FocusMode.LOOP) readLimit() ?: return@formDialog false else LimitChoice(FocusLimit())
                val plan=FocusPreset(original?.id ?: 0L,title,minutes,selected,
                    DeliveryTarget.entries[target.selectedItemPosition],limit.limit,limit.start)
                Store(this).use { it.savePreset(plan); FocusSchedule.arm(this,it.nextSchedule()) }
                if(plan.startMinute>=0 && (!notificationAccess() || !FocusWidgets.ready(this,plan.target))) toast(tr(R.string.limit_disabled))
                FocusWidgets.refresh(this); show(PRESETS_PAGE); true
            }
        }
    }
    if(original!=null) quietAction(tr(R.string.delete),body,"",palette.error) {
        alert().setTitle(tr(R.string.preset_delete,original.title(this))).setMessage(tr(R.string.preset_bind_reset))
            .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.delete)) { _,_ ->
                Store(this).use { it.removePreset(original.id); FocusSchedule.arm(this,it.nextSchedule()) }
                editor.dismiss(); FocusWidgets.refresh(this); show(PRESETS_PAGE)
            }.show()
    }.apply {
        id=R.id.preset_delete; gravity=Gravity.CENTER; setCompoundDrawables(null,null,null,null)
    }
}

private fun MainActivity.widgetChoices(plans: List<FocusPreset>) {
    val manager=AppWidgetManager.getInstance(this)
    val bound=Store(this).use { it.widgetBindings() }
    val types=listOf(FocusCompactWidget::class.java to "2 × 1",FocusWideWidget::class.java to "4 × 1",
        FocusSquareWidget::class.java to "2 × 2",FocusQuickWidget::class.java to "",
        FocusTodayWidget::class.java to "4 × 2")
    groupCaption(tr(R.string.preset_widgets))
    var list: LinearLayout?=null
    for((provider,size) in types) {
        val ids=manager.getAppWidgetIds(ComponentName(this,provider)).sorted()
        for((index,id) in ids.withIndex()) {
            for(slot in if(size.isEmpty()) listOf(25,35,45) else listOf(0)) {
                val parent=list ?: group().also { list=it }
                val label=when(slot) {
                    25 -> tr(R.string.preset_widget_left)
                    35 -> tr(R.string.preset_widget_middle)
                    45 -> tr(R.string.preset_widget_right)
                    else -> size
                }
                val slotName=if(ids.size==1) label else "$label · #${index+1}"
                val default=if(slot==0) tr(R.string.preset_default) else tr(R.string.minutes_value,slot)
                val choice=bound[id]?.get(slot)
                val line=settingLine(parent,"focus").apply { this.id=R.id.preset_bind }
                label(slotName,15f,parent=line).layoutParams=LinearLayout.LayoutParams(0,-2,1f)
                quietAction(choice?.title(this) ?: default,line,"down",palette.secondary) {
                    val items=listOf(default)+plans.map { it.title(this)+"\n"+presetDescription(it) }
                    alert().setTitle(tr(R.string.preset_bind)).setItems(items.toTypedArray()) { _,which ->
                        Store(this).use { it.bindWidget(id,slot,plans.getOrNull(which-1)?.id) }
                        FocusWidgets.refresh(this); show(PRESETS_PAGE)
                    }.show()
                }.apply {
                    layoutParams=LinearLayout.LayoutParams(-2,-2); maxWidth=dp(145); minWidth=dp(48)
                    textSize=14f; compoundDrawablePadding=dp(6); setPadding(0,0,0,0)
                    line.setOnClickListener { performClick() }
                }
            }
        }
    }
    if(list==null) label(tr(R.string.preset_no_widgets),13f)
}
