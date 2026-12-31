package com.focusinbox.app

import android.content.Context

/** The calendar rows are passive. Focus commands always address the same timer as the focus tab. */
data class TodayText(val title: String,val detail: String)

internal fun todayText(c: Context,book: TimeBook,agenda: Agenda,now: Long): TodayText {
    val current=agenda.current
    val next=agenda.next
    val active=book.current
    val task=active?.let { it.label.ifEmpty { book.project(it.project)?.title(c) } }
    val headline=task ?: current?.slot?.display(c,book)
    val following=when {
        current!=null && active!=null && active.project!=current.slot.project -> current
        else -> next
    }
    fun stamp(s: DatedSlot)=if(s.date==dayOf(now)) "" else s.date.toString().takeLast(5)+"  "
    val detail=when {
        following!=null && headline==null -> c.getString(R.string.ag_future)+"  "+stamp(following)+following.slot.range()
        following!=null -> {
            val name=if(following===current) R.string.ag_now else R.string.ag_next
            c.getString(name)+"  "+stamp(following)+slotTime(following.slot.from)+"  "+following.slot.display(c,book)
        }
        current!=null -> current.slot.range()
        active!=null -> c.getString(R.string.ag_no_next)
        else -> c.getString(R.string.ag_plan)
    }
    return TodayText(headline ?: next?.slot?.display(c,book) ?: c.getString(R.string.ag_empty),detail)
}
