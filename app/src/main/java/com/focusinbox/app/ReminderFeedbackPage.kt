package com.focusinbox.app

import android.app.AlertDialog
import android.text.TextUtils
import android.widget.LinearLayout
import android.widget.ScrollView

internal fun MainActivity.chooseFeedback(b: Batch) {
    val notices=Store(this).use { it.visibleNotices(b.id) }.filter { it.canRate() }
    if(notices.isEmpty()) { toast(tr(R.string.feedback_empty)); return }
    if(notices.size==1) { askFeedback(notices.first()); return }
    val body=formBody()
    lateinit var dialog: AlertDialog
    val ids=b.selectedIds()
    val (selected,skipped)=notices.partition { it.id in ids }
    fun section(title: Int,items: List<Notice>) {
        if(items.isEmpty()) return
        groupCaption(tr(title)+" · "+items.size,body).setTextColor(accent)
        items.forEachIndexed { index,n ->
            if(index>0) divider(body,0)
            val item=LinearLayout(this).apply {
                id=R.id.feedback_item; orientation=LinearLayout.VERTICAL
                minimumHeight=dp(54); setPadding(dp(4),dp(5),dp(4),dp(5))
                ripple(this); setOnClickListener { dialog.dismiss(); askFeedback(n) }
            }
            body.addView(item,LinearLayout.LayoutParams(-1,-2))
            val previous=items.getOrNull(index-1)
            if(previous?.pkg!=n.pkg || previous.title!=n.title)
                label(n.sourceName(),13f,true,item).apply { maxLines=1; ellipsize=TextUtils.TruncateAt.END }
            item.gravity=android.view.Gravity.CENTER_VERTICAL
            label(n.body,15f,parent=item).apply {
                maxLines=2; ellipsize=TextUtils.TruncateAt.END
                layoutParams=LinearLayout.LayoutParams(-1,-2)
                setCompoundDrawablesRelative(null,null,UiSymbols.drawable(context,"chevron",palette.secondary,17),null)
                compoundDrawablePadding=dp(10)
                contentDescription=n.sourceName()+" · "+n.body
            }
        }
    }
    section(R.string.feedback_selected,selected)
    section(R.string.feedback_skipped,skipped)
    dialog=alert().setTitle(tr(R.string.feedback_pick)).setView(ScrollView(this).apply { addView(body) })
        .setNegativeButton(tr(R.string.cancel),null).show()
}

private fun Notice.sourceName()=listOf(app,title).filter(String::isNotBlank).distinct().joinToString(" · ")

internal fun MainActivity.askFeedback(n: Notice) {
    val current=Store(this).use { it.voteOf(n.id) }
    val body=formBody()
    label(n.sourceName(),14f,true,body).setTextColor(accent)
    label(n.body,16f,parent=body).apply { maxLines=5; ellipsize=TextUtils.TruncateAt.END }
    val learn=n.hasConversation()
    label(if(learn) resources.getQuantityString(R.plurals.feedback_detail,FEEDBACK_THRESHOLD,FEEDBACK_THRESHOLD) else tr(R.string.feedback_no_title),13f,parent=body)
    lateinit var dialog: AlertDialog
    fun rate(vote: Vote?) {
        dialog.dismiss()
        if(!learn) {
            feedbackEditor(n.copy(title=""),if(vote==Vote.IMPORTANT) Feedback.KEEP else Feedback.MUTE,1)
            return
        }
        val result=Store(this).use { it.recordVote(n,vote) }
        when {
            result==null -> toast(tr(R.string.feedback_empty))
            vote==null -> toast(tr(R.string.feedback_cleared))
            result.suggest!=null -> feedbackEditor(n,result.suggest,1,suggested=true)
            else -> toast(tr(R.string.feedback_saved,result.count,FEEDBACK_THRESHOLD))
        }
    }
    fun option(vote: Vote,title: Int,viewId: Int) {
        button(tr(title),body,primary=current==vote) { rate(vote) }.apply {
            id=viewId; isSelected=current==vote
        }
    }
    option(Vote.IMPORTANT,R.string.feedback_important,R.id.feedback_important)
    option(Vote.NOISE,R.string.feedback_noise,R.id.feedback_noise)
    val builder=alert().setTitle(tr(R.string.feedback_title)).setView(ScrollView(this).apply { addView(body) })
        .setNegativeButton(tr(R.string.cancel),null)
    if(current!=null) builder.setNeutralButton(tr(R.string.feedback_undo)) { _,_ -> rate(null) }
    dialog=builder.show()
    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).apply {
        ripple(this); setTextColor(palette.secondary)
    }
}
