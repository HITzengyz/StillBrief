package com.focusinbox.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout

internal const val WIDGET_PAGE=14

private fun MainActivity.shapeName(shape: WidgetShape)=when(shape) {
    WidgetShape.COMPACT -> "2 × 1"
    WidgetShape.WIDE -> "4 × 1"
    WidgetShape.SQUARE -> "2 × 2"
    WidgetShape.QUICK -> tr(R.string.widget_look_quick)
}

internal fun MainActivity.widgetPage() {
    subpage(tr(R.string.preset_widgets))
    val options=mutableListOf(0 to WidgetShape.COMPACT)
    val names=mutableListOf(tr(R.string.widget_look_default))
    val manager=AppWidgetManager.getInstance(this)
    for((shape,type) in listOf(WidgetShape.COMPACT to FocusCompactWidget::class.java,
        WidgetShape.WIDE to FocusWideWidget::class.java,WidgetShape.SQUARE to FocusSquareWidget::class.java,
        WidgetShape.QUICK to FocusQuickWidget::class.java)) {
        val ids=manager.getAppWidgetIds(ComponentName(this,type)).sorted()
        ids.forEachIndexed { index,id ->
            options.add(id to shape)
            names.add(shapeName(shape)+if(ids.size==1) "" else " · #${index+1}")
        }
    }
    val selected=options.indexOfFirst { it.first==draft.widgetId }.coerceAtLeast(0)
    val (id,shape)=options[selected]
    val target=if(id==0) draft.widgetShape else shape
    var look=WidgetLook.read(this,id)
    val preview=FrameLayout(this).apply {
        this.id=R.id.widget_preview
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xff193156.toInt(),0xff496BA7.toInt(),0xff88AEDB.toInt())).apply { cornerRadius=dp(24).toFloat() }
    }
    content.addView(preview,LinearLayout.LayoutParams(-1,dp(208)).apply { topMargin=dp(10) })
    val choices=group()
    if(options.size>1) picker(choices,R.string.widget_look_target,names,selected,R.id.widget_target) {
        draft.widgetId=options[it].first
        show(WIDGET_PAGE)
    }
    if(id==0) picker(choices,R.string.widget_look_shape,WidgetShape.entries.map { shapeName(it) },target.ordinal,R.id.widget_shape) {
        draft.widgetShape=WidgetShape.entries[it]
        show(WIDGET_PAGE)
    }
    val style=picker(choices,R.string.widget_look_label,WidgetStyle.entries.map { tr(it.label) },
        look.style.ordinal,R.id.widget_option_style)
    val panel=picker(choices,R.string.widget_bg_label,WidgetPanel.entries.map { tr(it.label) },
        look.panel.ordinal,R.id.widget_option_background)
    val revert=if(id!=0) quietAction(tr(R.string.widget_look_revert),icon="refresh") {
        WidgetLook.reset(this,id); FocusWidgets.refresh(this); show(WIDGET_PAGE)
    }.apply { this.id=R.id.widget_revert } else null
    fun render() {
        revert?.visibility=if(WidgetLook.custom(this,id)) View.VISIBLE else View.GONE
        val now=System.currentTimeMillis()
        val sample=WidgetState("RUNNING",-1,now+813_000,0,35,true,4,false,true,"EMPTY",completed=2)
        val remote=when(target) {
            WidgetShape.COMPACT -> FocusWidgets.renderCompact(this,0,sample,now,look=look)
            WidgetShape.QUICK -> FocusWidgets.renderQuick(this,0,sample,now,look=look)
            else -> FocusWidgets.render(this,0,target==WidgetShape.WIDE,sample,now,look=look)
        }
        val view=remote.apply(this,preview)
        // Even keyboard activation of a preview must not send a real command.
        fun disable(v: View) {
            v.setOnClickListener(null); v.isClickable=false; v.isFocusable=false
            if(v is ViewGroup) for(i in 0 until v.childCount) disable(v.getChildAt(i))
        }
        disable(view)
        val width=if(target==WidgetShape.WIDE) -1 else dp(172)
        val height=if(target==WidgetShape.SQUARE) dp(168) else dp(72)
        preview.removeAllViews()
        preview.addView(view,FrameLayout.LayoutParams(width,height,Gravity.CENTER).apply {
            if(width==-1) { leftMargin=dp(8); rightMargin=dp(8) }
        })
    }
    fun applyChange(next: WidgetLook) {
        look=next
        look.save(this,id)
        render()
        FocusWidgets.refresh(this)
    }
    entry(group(),R.string.task_slots,icon="calendar") { taskShortcuts() }
    render()
    watchPicker(style,look.style.ordinal) { applyChange(look.copy(style=WidgetStyle.entries[it])) }
    watchPicker(panel,look.panel.ordinal) { applyChange(look.copy(panel=WidgetPanel.entries[it])) }
}
