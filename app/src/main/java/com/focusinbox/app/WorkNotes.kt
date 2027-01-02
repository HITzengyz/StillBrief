package com.focusinbox.app

import android.text.InputFilter
import android.view.View
import android.widget.Button
import android.widget.LinearLayout

// The same project + label identifies a continuing task, even on another day.
// Notes are local. Only the digest of the label is used as a storage key.
internal fun workKey(project:String,label:String)="nextStep/"+sha(project+"\u0000"+label.trim())

internal fun Store.rememberTask(log:TaskLog) {
    set("latestTaskNote",workKey(log.project,log.label))
}

internal fun MainActivity.workNote(parent:LinearLayout,key:String,back:Int) {
    val text=Store(this).use { it.value(key) }
    quietAction(text?.let { tr(R.string.work_resume,it) } ?: tr(R.string.work_write),parent,"edit") {
        editWorkNote(key) { show(back) }
    }.apply { id=R.id.resume_note;textSize=14f;maxLines=2 }
}

internal fun MainActivity.editWorkNote(key:String,after:()->Unit) {
    val body=fields()
    val text=Store(this).use { it.value(key) }.orEmpty()
    val input=field(tr(R.string.work_prompt),text,multiline=true,parent=body).apply {
        id=R.id.resume_edit
        filters=arrayOf(InputFilter.LengthFilter(280))
        setSelection(text.length)
    }
    alert().setTitle(tr(R.string.work_write)).setView(body)
        .setNegativeButton(tr(R.string.cancel),null)
        .setPositiveButton(tr(R.string.task_save)) { _,_->
            Store(this).use { it.set(key,input.text.toString().trim().ifEmpty { null }) }
            after()
        }.show()
}

internal fun MainActivity.renderWorkNote(button:Button,db:Store,t:Store.Timer,expanded:Boolean) {
    val key=db.value("currentNote") ?: return
    val text=db.value(key)
    val show=t.state=="IDLE" || expanded || text!=null
    button.visibility=if(show) View.VISIBLE else View.GONE
    if(button.tag!=(key to text)) {
        button.tag=key to text
        button.text=text?.let { tr(R.string.work_resume,it) } ?: tr(R.string.work_write)
        button.setOnClickListener { editWorkNote(key) { button.tag=null } }
    }
}
