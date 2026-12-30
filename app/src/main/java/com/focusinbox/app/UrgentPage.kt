package com.focusinbox.app

import android.widget.LinearLayout

internal const val URGENT_PAGE=16

internal fun MainActivity.urgentPage() {
    subpage(tr(R.string.urgent_title))
    val controls=group()
    switchRow(controls,R.string.urgent_switch,settings.urgentAlerts,R.id.urgent_toggle) { toggle,on ->
        if(!on) settings.urgentAlerts=false
        else {
            toggle.isChecked=false
            alert().setTitle(tr(R.string.urgent_question)).setMessage(tr(R.string.urgent_cost))
                .setNegativeButton(tr(R.string.cancel),null)
                .setPositiveButton(tr(R.string.urgent_confirm)) { _,_ ->
                    settings.urgentAlerts=true; toggle.isChecked=true
                }.show()
        }
    }
    label(tr(if(settings.enabled) R.string.urgent_support else R.string.urgent_require_ai),13f)
        .setTextColor(if(settings.enabled) palette.secondary else palette.waiting)

    val examples=group(R.string.urgent_examples)
    entry(examples,R.string.urgent_example_now,tr(R.string.urgent_now),tone=accent)
    entry(examples,R.string.urgent_example_later,tr(R.string.urgent_later))
    val contacts=group(R.string.urgent_contacts)
    val names=settings.urgentNames
    names.sorted().forEach { name ->
        val line=settingLine(contacts)
        label(name,15f,parent=line).layoutParams=LinearLayout.LayoutParams(0,-2,1f)
        quietAction(tr(R.string.rule_remove),line,"",palette.secondary) {
            settings.urgentNames=settings.urgentNames-name
            show(URGENT_PAGE)
        }.apply {
            id=R.id.urgent_remove
            contentDescription=tr(R.string.rule_remove)+" · "+name
            setCompoundDrawables(null,null,null,null)
            gravity=android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
            minWidth=dp(48); minimumWidth=dp(48); setPadding(dp(8),0,0,0)
            layoutParams=LinearLayout.LayoutParams(-2,-2)
        }
    }
    if(names.isNotEmpty()) divider(contacts,0)
    quietAction(tr(R.string.urgent_add),contacts,"") {
        val body=formBody()
        val input=field(tr(R.string.urgent_name),"",parent=body).apply {
            id=R.id.urgent_name
            hint=tr(R.string.urgent_name_hint); setHintTextColor(palette.secondary)
        }
        formDialog(R.string.urgent_add,body,R.string.prefs_save) {
            val name=input.text.toString().trim()
            if(name.isBlank() || names.any { it.equals(name,true) }) {
                input.error=tr(R.string.urgent_invalid); false
            } else {
                settings.urgentNames=names+name
                show(URGENT_PAGE)
                true
            }
        }
    }.apply {
        id=R.id.urgent_add; setCompoundDrawables(null,null,null,null); setPadding(0,0,0,0)
    }
    label(tr(R.string.urgent_scope),13f).setTextColor(palette.secondary)
}
