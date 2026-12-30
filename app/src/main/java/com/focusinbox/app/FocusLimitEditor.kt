package com.focusinbox.app

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout

internal fun FocusLimit.description(c: Context)=when {
    rounds>0 -> c.getString(R.string.limit_after,rounds)
    until>=0 -> c.getString(R.string.limit_until,clockText(until))
    else -> c.getString(R.string.limit_unlimited)
}

internal data class LimitChoice(val limit: FocusLimit,val start: Int=-1)

internal fun MainActivity.limitFields(parent: LinearLayout,initial: FocusLimit,daily: Boolean,
    start: Int=-1): ()->LimitChoice? {
    fun section(into: LinearLayout)=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL; into.addView(this,LinearLayout.LayoutParams(-1,-2))
    }
    fun time(into: LinearLayout,title: Int,value: Int,viewId: Int)=field(tr(title),clockText(value),parent=into).apply {
        id=viewId; inputType=InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
        setSelectAllOnFocus(true)
    }
    val kind=picker(parent,R.string.limit_label,listOf(tr(R.string.limit_unlimited),tr(R.string.limit_by_round),
        tr(R.string.limit_by_time)),when { initial.rounds>0 -> 1; initial.until>=0 -> 2; else -> 0 },R.id.limit_kind)
    val counts=section(parent)
    val rounds=field(tr(R.string.limit_round_label),(initial.rounds.takeIf { it>0 } ?: 4).toString(),parent=counts).apply {
        id=R.id.limit_rounds; inputType=InputType.TYPE_CLASS_NUMBER; setSelectAllOnFocus(true)
    }
    val times=section(parent)
    val dailyRow=if(daily) section(times) else null
    val range=row(times).apply { isBaselineAligned=false; gravity=android.view.Gravity.BOTTOM }
    fun column()=section(range).apply { layoutParams=LinearLayout.LayoutParams(0,-2,1f) }
    val from=column().apply { (layoutParams as LinearLayout.LayoutParams).marginEnd=dp(12) }
    val startAt=time(from,R.string.limit_daily_time,start.takeIf { it>=0 } ?: 9*60,R.id.limit_start)
    val until=time(column(),R.string.limit_time_label,initial.until.takeIf { it>=0 } ?: 18*60,R.id.limit_time)
    val help=label("",13f,parent=times)
    fun hint() {
        val begin=clockMinute(startAt.text.toString())
        val end=clockMinute(until.text.toString())
        help.text=tr(when {
            from.visibility!=View.VISIBLE -> R.string.limit_time_hint
            begin!=null && end!=null && begin>end -> R.string.limit_overnight
            else -> R.string.limit_daily_hint
        })
    }
    fun enabled(on: Boolean) { from.visibility=if(on) View.VISIBLE else View.GONE; hint() }
    val auto=dailyRow?.let {
        switchRow(it,R.string.limit_daily_label,start>=0,R.id.limit_daily) { _,on -> enabled(on) }
    }
    until.onEdit { hint() }; startAt.onEdit { hint() }
    enabled(start>=0)
    fun showFields(index: Int) {
        counts.visibility=if(index==1) View.VISIBLE else View.GONE
        times.visibility=if(index==2) View.VISIBLE else View.GONE
    }
    showFields(kind.selectedItemPosition)
    watchPicker(kind,kind.selectedItemPosition,::showFields)
    fun invalid(field: EditText,error: Int): LimitChoice? {
        field.error=tr(error); field.requestFocus()
        return null
    }
    return read@{
        when(kind.selectedItemPosition) {
            1 -> {
                val count=rounds.text.toString().toIntOrNull()
                if(count==null || count !in 1..999) invalid(rounds,R.string.limit_round_error)
                else LimitChoice(FocusLimit(rounds=count))
            }
            2 -> {
                val end=clockMinute(until.text.toString()) ?: return@read invalid(until,R.string.limit_time_error)
                val begin=if(auto?.isChecked==true) clockMinute(startAt.text.toString())
                    ?: return@read invalid(startAt,R.string.limit_time_error) else -1
                if(begin==end) invalid(startAt,R.string.limit_equal_error)
                else LimitChoice(FocusLimit(until=end),begin)
            }
            else -> LimitChoice(FocusLimit())
        }
    }
}

internal fun MainActivity.chooseLimit(initial: FocusLimit,onApply: (FocusLimit)->Unit) {
    val body=formBody()
    val read=limitFields(body,initial,false)
    formDialog(R.string.limit_title,body,R.string.limit_apply) {
        val choice=read() ?: return@formDialog false
        onApply(choice.limit)
        true
    }
}
