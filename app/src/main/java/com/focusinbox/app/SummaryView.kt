package com.focusinbox.app

import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import java.time.Instant
import java.time.ZoneId

/** Related records are batch-level evidence, including local keeps. Older records may have no IDs. */
internal fun Batch.selectedIds()=ids.splitToSequence(',').mapNotNull { it.trim().toLongOrNull() }.toSet()

internal fun List<Batch>.quietRuns(zone: ZoneId=ZoneId.systemDefault()): List<List<Batch>> {
    val groups=mutableListOf<MutableList<Batch>>()
    fun Batch.localDate()=Instant.ofEpochMilli(created).atZone(zone).toLocalDate()
    for(batch in this) {
        val previous=groups.lastOrNull()?.last()
        // An ID gap could be a pinned failure between two quiet checks.
        if(previous!=null && previous.state=="EMPTY" && batch.state=="EMPTY" &&
            previous.id==batch.id+1 && previous.localDate()==batch.localDate()) groups.last().add(batch)
        else groups.add(mutableListOf(batch))
    }
    return groups
}

internal fun MainActivity.expandable(parent: LinearLayout,title: String,id: Int,fill: (LinearLayout)->Unit) {
    val details=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; visibility=View.GONE }
    lateinit var control: Button
    control=quietAction(title,parent,"down",palette.secondary) {
        val opening=details.visibility!=View.VISIBLE
        if(opening && details.childCount==0) fill(details)
        UiMotion.changeLayout(parent) {
            control.text=if(opening) tr(R.string.summary_collapse) else title
            control.setCompoundDrawablesWithIntrinsicBounds(null,null,
                UiSymbols.drawable(this,if(opening) "up" else "down",palette.secondary,18),null)
            details.visibility=if(opening) View.VISIBLE else View.GONE
        }
    }.apply {
        this.id=id; textSize=14f; setPadding(dp(4),0,dp(4),0)
    }
    parent.addView(details,LinearLayout.LayoutParams(-1,-2))
}
