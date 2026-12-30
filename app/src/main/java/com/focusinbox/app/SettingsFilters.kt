package com.focusinbox.app

import android.view.Gravity
import android.widget.LinearLayout

internal fun MainActivity.filtersPage() {
    subpage(tr(R.string.prefs_filters))
    val saved=draft.filter ?: FilterEditor(settings.prompt,settings.groupLevel,settings.mailLevel)
    val keep=group(R.string.prefs_filter_keep)
    listOf(R.string.prefs_filter_private,R.string.prefs_filter_calls).forEach { title ->
        val line=entry(keep,title)
        (line.getChildAt(0) as android.widget.TextView).setCompoundDrawablesRelative(
            null,null,UiSymbols.drawable(this,"check",palette.success,20),null)
    }
    label(tr(R.string.prefs_filter_lock),13f)
    val ai=group(R.string.prefs_filter_ai)
    val labels=listOf(R.string.prefs_filter_normal,R.string.prefs_filter_more,R.string.prefs_filter_less).map { tr(it) }
    val groupLevel=picker(ai,R.string.prefs_filter_groups,labels,saved.groups.ordinal,R.id.group_pref) {}
    val mailLevel=picker(ai,R.string.prefs_filter_mail,labels,saved.mail.ordinal,R.id.mail_pref) {}
    divider(ai,0)
    val prompt=field(tr(R.string.prefs_filter_prompt),saved.text,multiline=true,parent=ai).apply {
        minLines=2; maxLines=6; gravity=Gravity.START or Gravity.TOP
        hint=tr(R.string.prefs_filter_hint); setHintTextColor(palette.secondary)
        (layoutParams as LinearLayout.LayoutParams).bottomMargin=dp(12)
    }
    fun current()=FilterEditor(prompt.text.toString(),FilterLevel.entries[groupLevel.selectedItemPosition],
        FilterLevel.entries[mailLevel.selectedItemPosition])
    captureForm={ draft.filter=current() }
    val blocked=group(R.string.prefs_filter_block)
    quietAction(tr(R.string.prefs_filter_add),blocked,"plus") {
        alert().setTitle(tr(R.string.prefs_filter_actions))
            .setItems(arrayOf(tr(R.string.prefs_filter_app),tr(R.string.prefs_filter_record))) { _,which ->
                if(which==0) chooseExcludedApp() else chooseExcludedNotice()
            }.show()
    }.setPadding(0,0,0,0)
    val rules=Store(this).use { it.filters() }
    if(rules.isEmpty()) label(tr(R.string.prefs_filter_guide),13f)
    rules.forEach { rule ->
        val line=settingLine(blocked)
        val text=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        line.addView(text,LinearLayout.LayoutParams(0,-2,1f))
        label(rule.app,15f,true,text).setPadding(0,dp(10),0,0)
        val type=when(rule.kind) {
            "app" -> tr(R.string.filter_kind_app)
            "body" -> tr(R.string.filter_kind_body)
            else -> tr(R.string.filter_kind_channel)
        }
        label(if(rule.kind=="app") type else type+" · "+rule.value.ifBlank { tr(R.string.body_empty) },13f,parent=text)
            .apply { maxLines=3; ellipsize=android.text.TextUtils.TruncateAt.END; setPadding(0,dp(3),0,dp(10)) }
        quietAction(tr(R.string.prefs_filter_reset),line,"") {
            Store(this).use { it.removeFilter(rule.id) }
            toast(tr(R.string.filter_removed)); show(3)
        }.apply {
            layoutParams=LinearLayout.LayoutParams(-2,-2); minWidth=0; maxWidth=dp(108)
            textSize=13f; setCompoundDrawables(null,null,null,null); setPadding(dp(8),0,0,0)
            contentDescription=tr(R.string.prefs_filter_reset)+" · "+rule.app+" · "+type
        }
    }
    saveBar(R.string.prefs_filter_save) {
        if(settings.saveFilter(current())) {
            captureForm=null; draft.filter=null
            toast(tr(R.string.prefs_saved)); closePage()
        } else toast(tr(R.string.prefs_saved_error))
    }
}

private fun MainActivity.chooseExcludedApp() {
    val apps=Store(this).use { it.apps() }
    if(apps.isEmpty()) toast(tr(R.string.no_apps))
    else alert().setTitle(tr(R.string.choose_app_title)).setItems(apps.map { it.second }.toTypedArray()) { _,i ->
        alert().setTitle(tr(R.string.exclude_app_title,apps[i].second)).setMessage(tr(R.string.exclude_app_help))
            .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.exclude)) { _,_ ->
                Store(this).use { it.addFilter("app",apps[i].first,apps[i].second) }
                show(3)
            }.show()
    }.show()
}

private fun MainActivity.chooseExcludedNotice() {
    val recent=Store(this).use { it.recent() }
    if(recent.isEmpty()) toast(tr(R.string.design_no_notifications))
    else alert().setTitle(tr(R.string.prefs_filter_record)).setItems(recent.map {
        listOf(it.app,it.title,it.body).filter(String::isNotBlank).joinToString(" · ").take(100)
    }.toTypedArray()) { _,index -> filterNotice(recent[index],3) }.show()
}
