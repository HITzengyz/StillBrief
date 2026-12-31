package com.focusinbox.app

import android.content.Context
import android.graphics.Color
import android.os.Build
import android.view.View
import android.widget.RemoteViews

enum class WidgetStyle(val label: Int) {
    INFO(R.string.widget_look_info), MINIMAL(R.string.widget_look_simple), PROGRESS(R.string.widget_look_progress)
}
enum class WidgetPanel(val label: Int) {
    THEME(R.string.widget_bg_theme), GLASS(R.string.widget_bg_glass), SOLID(R.string.widget_bg_solid), CLEAR(R.string.widget_bg_clear)
}

data class WidgetLook(val style: WidgetStyle=WidgetStyle.INFO,val panel: WidgetPanel=WidgetPanel.THEME) {
    companion object {
        private fun prefs(c: Context)=c.getSharedPreferences("widget_looks",Context.MODE_PRIVATE)
        fun custom(c: Context,id: Int)=id!=0 && prefs(c).contains("style$id")
        fun read(c: Context,id: Int=0): WidgetLook {
            val key=if(custom(c,id)) id else 0
            val prefs=prefs(c)
            val style=prefs.getString("style$key",null)
            val panel=prefs.getString("panel$key",null)
            return WidgetLook(WidgetStyle.entries.firstOrNull { it.name==style } ?: WidgetStyle.INFO,
                WidgetPanel.entries.firstOrNull { it.name==panel } ?: WidgetPanel.THEME)
        }
        fun reset(c: Context,id: Int) { prefs(c).edit().remove("style$id").remove("panel$id").apply() }
    }
    fun save(c: Context,id: Int) { prefs(c).edit().putString("style$id",style.name).putString("panel$id",panel.name).apply() }
}

internal enum class WidgetShape { COMPACT, WIDE, SQUARE, QUICK, TODAY }
internal data class WidgetTick(val layout: Int,val digits: Boolean,val bar: Boolean)
internal fun progressValue(left: Long,span: Long)=
    (1000-1000*left.coerceAtLeast(0)/span.coerceAtLeast(1)).coerceIn(0,1000).toInt()

/** Write both sides of visibility, background and text changes: launchers reuse the previous views. */
internal fun RemoteViews.applyLook(c: Context,shape: WidgetShape,look: WidgetLook,state: WidgetState,
    now: Long,issue: Boolean,action: WidgetAction,primaryLabel: Int) {
    val quick=shape==WidgetShape.QUICK
    val full=shape==WidgetShape.WIDE || shape==WidgetShape.SQUARE || shape==WidgetShape.TODAY
    val minimal=look.style==WidgetStyle.MINIMAL
    val darkPanel=look.panel!=WidgetPanel.THEME
    val mode=if(shape==WidgetShape.TODAY && darkPanel) AppearanceMode.DARK else Appearance.mode(c)
    fun variant(system: Int,light: Int,dark: Int)=when(mode) {
        AppearanceMode.SYSTEM -> system
        AppearanceMode.LIGHT -> light
        AppearanceMode.DARK -> dark
    }
    fun visible(view: Int,on: Boolean)=setViewVisibility(view,if(on) View.VISIBLE else View.GONE)
    fun themedText(view: Int,system: Int,light: Int,dark: Int) {
        val color=if(darkPanel) dark else variant(system,light,dark)
        if(Build.VERSION.SDK_INT>=31) setColor(view,"setTextColor",color) else setTextColor(view,c.getColor(color))
    }
    val panel=when(look.panel) {
        WidgetPanel.THEME -> variant(R.drawable.widget_background,R.drawable.widget_background_light,R.drawable.widget_background_dark)
        WidgetPanel.GLASS -> R.drawable.widget_panel_glass
        WidgetPanel.SOLID -> R.drawable.widget_panel_ink
        WidgetPanel.CLEAR -> 0
    }
    setInt(if(shape==WidgetShape.TODAY) R.id.today_panel else R.id.widget_root,"setBackgroundResource",panel)
    themedText(R.id.widget_time_static,R.color.sb_text,R.color.sb_light_text,R.color.sb_dark_text)
    if(darkPanel) setTextColor(R.id.widget_status,when {
        !issue -> Color.rgb(223,235,255)
        state.lastState=="WAITING_RETRY" -> Color.rgb(255,220,148)
        else -> Color.rgb(255,183,183)
    })
    if(full) {
        themedText(R.id.widget_mode,R.color.sb_accent,R.color.sb_light_accent,R.color.sb_dark_accent)
        if(shape==WidgetShape.SQUARE) themedText(R.id.widget_brand,R.color.sb_text,R.color.sb_light_text,R.color.sb_dark_text)
        visible(R.id.widget_caption,!minimal || (shape!=WidgetShape.SQUARE && (issue || state.busy)))
    }
    val bar=look.style==WidgetStyle.PROGRESS && state.active
    visible(R.id.widget_progress,bar)
    if(bar) setProgressBar(R.id.widget_progress,1000,progressValue(state.remainingAt(now),state.span),false)

    val info=look.style==WidgetStyle.INFO && state.timerState=="RUNNING" && !issue && !state.busy
    val recap=if(info) when(state.lastState) {
        "DONE" -> c.getString(R.string.widget_look_sent)
        "EMPTY","NO_NEW" -> c.getString(R.string.widget_look_quiet)
        else -> null
    } else null
    val showRound=info && state.loop && (state.completed>0 || recap!=null)
    val status=if(quick) issue || showRound || recap!=null else issue || state.busy || !minimal
    visible(R.id.widget_status,status)
    if(showRound || recap!=null) {
        val round=if(showRound) c.getString(R.string.widget_look_round,state.completed+1) else null
        setTextViewText(R.id.widget_status,listOfNotNull(round,recap).joinToString(" · "))
    }
    fun button(view: Int,type: WidgetAction,label: Int,regular: Int) {
        val icon=when(type) {
            WidgetAction.START,WidgetAction.RESUME -> R.drawable.widget_action_play
            WidgetAction.PAUSE -> R.drawable.widget_action_pause
            WidgetAction.END -> R.drawable.widget_action_end
            WidgetAction.ANALYZE -> R.drawable.widget_action_analyze
            else -> null
        }
        setContentDescription(view,c.getString(label))
        if(minimal && icon!=null) {
            setTextViewText(view,"")
            setInt(view,"setBackgroundResource",icon)
        } else setInt(view,"setBackgroundResource",regular)
    }
    button(R.id.widget_primary,action,primaryLabel,variant(R.drawable.widget_primary_background,
        R.drawable.widget_primary_background_light,R.drawable.widget_primary_background_dark))
    if(shape==WidgetShape.TODAY) {
        themedText(R.id.today_title,R.color.sb_text,R.color.sb_light_text,R.color.sb_dark_text)
        themedText(R.id.today_detail,R.color.sb_secondary,R.color.sb_light_secondary,R.color.sb_dark_secondary)
        button(R.id.today_pause,WidgetAction.PAUSE,R.string.task_pause,variant(R.drawable.widget_secondary_background,
            R.drawable.widget_secondary_background_light,R.drawable.widget_secondary_background_dark))
        for(id in listOf(R.id.widget_secondary,R.id.today_pause)) {
            val color=variant(R.color.sb_accent,R.color.sb_light_accent,R.color.sb_dark_accent)
            if(Build.VERSION.SDK_INT>=31) setColor(id,"setTextColor",color) else setTextColor(id,c.getColor(color))
        }
        val ink=variant(R.color.sb_on_accent,R.color.sb_light_on_accent,R.color.sb_dark_on_accent)
        if(Build.VERSION.SDK_INT>=31) setColor(R.id.widget_primary,"setTextColor",ink) else setTextColor(R.id.widget_primary,c.getColor(ink))
    }
    if(full) button(R.id.widget_secondary,WidgetAction.END,R.string.widget_end,variant(R.drawable.widget_secondary_background,
        R.drawable.widget_secondary_background_light,R.drawable.widget_secondary_background_dark))
}
