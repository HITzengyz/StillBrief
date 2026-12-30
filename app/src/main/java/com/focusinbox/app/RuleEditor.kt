package com.focusinbox.app

import android.app.AlertDialog
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView

internal val Feedback.titleId get()=when(this) {
    Feedback.KEEP -> R.string.rule_keep
    Feedback.TODAY -> R.string.rule_today
    Feedback.MENTIONS -> R.string.rule_mentions
    Feedback.MUTE -> R.string.rule_mute
}

internal fun MainActivity.matchText(m: NoticeMatch)=listOfNotNull(
    m.title.takeIf(String::isNotBlank)?.let { tr(R.string.rule_title,it) },
    m.words.takeIf { it.isNotEmpty() }?.let { tr(R.string.rule_contains,it.joinToString(" / ")) }
).joinToString(" · ")

internal fun MainActivity.formBody()=LinearLayout(this).apply {
    orientation=LinearLayout.VERTICAL
    setPadding(dp(24),dp(8),dp(24),dp(8))
}

internal fun MainActivity.formDialog(title: Int,body: LinearLayout,save: Int,commit: ()->Boolean): AlertDialog {
    val dialog=alert().setTitle(tr(title)).setView(ScrollView(this).apply { addView(body) })
        .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(save),null).show()
    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener { if(commit()) dialog.dismiss() }
    return dialog
}

internal fun MainActivity.matchFields(parent: LinearLayout,initialTitle: String=""): Pair<EditText,EditText> {
    fun input(label: Int,value: String,hint: Int,viewId: Int)=field(tr(label),value,parent=parent).apply {
        id=viewId; this.hint=tr(hint); setHintTextColor(palette.secondary)
    }
    return input(R.string.rule_scope,initialTitle,R.string.rule_scope_hint,R.id.rule_title_input) to
        input(R.string.rule_words,"",R.string.rule_words_hint,R.id.rule_words_input)
}

/** Local preview only. Show the scope before saving and keep the complete sample one tap away. */
internal fun MainActivity.previewRules(parent: LinearLayout,muting: Boolean,caption: Int=R.string.rule_preview): (Boolean,(Notice)->Boolean)->Unit {
    val sample=Store(this).use { it.previewSample() }
    val panel=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    parent.addView(panel,LinearLayout.LayoutParams(-1,-2))
    return { valid,match ->
        panel.removeAllViews()
        if(!valid) label(tr(R.string.rule_empty),13f,parent=panel)
        else {
            val matches=sample.filter(match)
            label(tr(caption,sample.size,matches.size),14f,true,panel).id=R.id.rule_preview
            val important=matches.count { it.kind=="private" || it.kind=="missed_call" }
            if(muting && important>0)
                label(tr(R.string.rule_preview_kept,important),13f,parent=panel).setTextColor(palette.waiting)
            fun draw(list: LinearLayout,rows: List<Notice>) {
                rows.forEach { n ->
                    label(listOf(n.app,n.title,n.body).filter(String::isNotBlank).joinToString(" · "),13f,parent=list)
                        .apply { maxLines=2; ellipsize=android.text.TextUtils.TruncateAt.END }
                }
            }
            draw(panel,matches.take(2))
            if(matches.size>2) expandable(panel,tr(R.string.rule_preview_more),View.NO_ID) { draw(it,matches.drop(2)) }
        }
    }
}

internal fun MainActivity.feedbackEditor(n: Notice,action: Feedback,returnPage: Int,suggested: Boolean=false) {
    if(Store(this).use { it.isFiltered(n) }) { toast(tr(R.string.rule_blocked)); return }
    val body=formBody()
    val mentions=action==Feedback.MENTIONS
    if(suggested) {
        label(resources.getQuantityString(R.plurals.feedback_why,FEEDBACK_THRESHOLD,FEEDBACK_THRESHOLD,n.title),14f,parent=body).id=R.id.feedback_offer
        label(n.app+" · "+tr(action.titleId),16f,true,body).setTextColor(accent)
    } else label(n.app,16f,true,body)
    val help=when(action) {
        Feedback.KEEP -> R.string.rule_keep_hint
        Feedback.TODAY -> R.string.rule_today_hint
        Feedback.MENTIONS -> R.string.rule_mentions_hint
        Feedback.MUTE -> R.string.rule_mute_hint
    }
    label(tr(help),13f,parent=body)
    val (title,words)=if(mentions) {
        field(tr(R.string.rule_group),n.title,parent=body).apply { id=R.id.rule_title_input } to
            field(tr(R.string.rule_alias),"",parent=body).apply {
                id=R.id.rule_words_input; hint=tr(R.string.rule_alias_hint); setHintTextColor(palette.secondary)
            }
    } else matchFields(body,n.title)
    if(n.title.isBlank() && n.body.isNotBlank()) {
        words.setText(n.body.split('，',',','、','\n').first().take(80))
    }
    val preview=if(mentions) previewRules(body,false,R.string.rule_preview_mentions) else previewRules(body,action!=Feedback.KEEP)
    fun valid(m: NoticeMatch)=if(mentions) m.title.isNotBlank() else m.valid
    fun match()=NoticeMatch(n.pkg,n.app,title.text.toString().trim(),words.text.toString())
    val dialog=formDialog(if(suggested) R.string.feedback_offer else action.titleId,body,R.string.filter_save) {
        val m=match()
        if(!valid(m)) false else {
            val rule=if(action==Feedback.TODAY) MessageRule.today(m,System.currentTimeMillis()) else MessageRule(m,action)
            Store(this).use { it.saveRule(rule) }
            toast(tr(R.string.rule_added)); show(returnPage)
            true
        }
    }
    fun update() {
        val m=match()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled=valid(m)
        preview(valid(m)) { if(mentions) m.isGroup(it) && m.mentioned(it) else m.matches(it) }
    }
    title.onEdit(::update); words.onEdit(::update); update()
}

internal fun MainActivity.confirmExclusion(rule: Store.Filter,scope: String,returnPage: Int) {
    val body=formBody()
    label(scope,15f,parent=body)
    label(tr(R.string.filter_effect_help),13f,parent=body)
    previewRules(body,true)(true,rule::matches)
    formDialog(R.string.filter_save_title,body,R.string.filter_save) {
        Store(this).use { it.addFilter(rule.kind,rule.pkg,rule.app,rule.value) }
        FocusWidgets.refresh(this)
        toast(tr(R.string.filter_saved)); show(returnPage); true
    }
}

internal fun MainActivity.feedbackList() {
    val rules=Store(this).use { it.messageRules() }.filter { it.expiresAt==0L || it.expiresAt>System.currentTimeMillis() }
    val group=group(R.string.rule_list)
    quietAction(tr(R.string.rule_add),group,"plus") { chooseNotice() }.apply {
        id=R.id.rule_add; setPadding(0,0,0,0)
    }
    if(rules.isEmpty()) label(tr(R.string.rule_edit_hint),13f)
    rules.forEach { rule ->
        val line=settingLine(group)
        val text=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        line.addView(text,LinearLayout.LayoutParams(0,-2,1f))
        label(rule.match.app+" · "+tr(rule.action.titleId),14f,true,text).setPadding(0,dp(10),0,0)
        val detail=if(rule.action==Feedback.MENTIONS) {
            val names=rule.match.words.joinToString(" / ") { "@"+it.trimStart('@','＠') }
            rule.match.title+if(names.isBlank()) "" else " · "+tr(R.string.rule_alias_match,names)
        } else matchText(rule.match)
        label(detail,13f,parent=text).setPadding(0,dp(4),0,dp(10))
        quietAction(tr(R.string.rule_remove),line,"") {
            Store(this).use { it.removeRule(rule.id) }
            toast(tr(R.string.rule_removed)); show(3)
        }.apply {
            id=R.id.rule_remove; layoutParams=LinearLayout.LayoutParams(-2,-2)
            minWidth=dp(48); textSize=13f; setCompoundDrawables(null,null,null,null)
            setPadding(dp(8),0,0,0); contentDescription=tr(R.string.rule_remove)+" · "+detail
        }
    }
}
