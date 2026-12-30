package com.focusinbox.app

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

internal const val AI_PAGE = 6
internal const val DELIVERY_PAGE = 7
internal const val CHECK_PAGE = 8
internal const val DATA_PAGE = 9
internal const val ABOUT_PAGE = 10
internal const val DIM_PAGE = 11

internal fun MainActivity.groupCaption(title: String, parent: LinearLayout=content) =
    label(title,13f,true,parent).apply {
        setPadding(dp(4),dp(17),0,dp(7))
        if(android.os.Build.VERSION.SDK_INT>=28) isAccessibilityHeading=true
    }

internal fun MainActivity.group(title: Int?=null, parent: LinearLayout=content): LinearLayout {
    if(title!=null) groupCaption(tr(title),parent)
    return card(parent).apply {
        (layoutParams as LinearLayout.LayoutParams).apply { topMargin=if(title==null) dp(8) else 0; bottomMargin=0 }
        setPadding(dp(15),dp(3),dp(15),dp(3))
    }
}

internal fun MainActivity.ripple(view: View) {
    view.background=RippleDrawable(ColorStateList.valueOf(palette.ripple),ColorDrawable(Color.TRANSPARENT),null)
}

internal fun MainActivity.settingLine(parent: LinearLayout, symbol: String=""): LinearLayout {
    if(parent.childCount>0) {
        divider(parent,0)
        if(symbol.isNotEmpty()) (parent.getChildAt(parent.childCount-1).layoutParams as LinearLayout.LayoutParams).marginStart=dp(32)
    }
    return row(parent).apply {
        minimumHeight=dp(52)
        if(symbol.isNotEmpty()) addView(ImageView(context).apply {
            setImageDrawable(UiSymbols.drawable(context,symbol,palette.secondary,21))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(21),dp(21)).apply { marginEnd=dp(11) })
    }
}

internal fun MainActivity.entry(parent: LinearLayout, title: Int, value: String="", icon: String="",
    rowId: Int=View.NO_ID, tone: Int=palette.secondary, action: (() -> Unit)?=null): LinearLayout {
    val line=settingLine(parent,icon)
    line.id=rowId
    label(tr(title),15f,parent=line).apply {
        layoutParams=LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=dp(6) }
    }
    if(value.isNotEmpty()) label(value,14f,parent=line).apply {
        setTextColor(tone); gravity=Gravity.END
        maxWidth=(resources.displayMetrics.widthPixels*0.36f).toInt()
    }
    if(action!=null) {
        line.addView(ImageView(this).apply {
            setImageDrawable(UiSymbols.drawable(context,"chevron",palette.secondary,16))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(16),dp(16)).apply { marginStart=dp(4) })
        ripple(line); line.setOnClickListener { action() }
    }
    return line
}

internal fun MainActivity.switchRow(parent: LinearLayout, title: Int, on: Boolean, viewId: Int,
    icon: String="", change: (Switch,Boolean) -> Unit): Switch {
    val line=settingLine(parent,icon)
    return Switch(this).also { toggle ->
        UiStyle.toggle(toggle)
        toggle.apply {
            id=viewId; text=tr(title); textSize=15f; minimumHeight=dp(52)
            switchPadding=dp(8); isChecked=on; isSaveEnabled=false
            setOnClickListener { change(this,isChecked) }
        }
        line.addView(toggle,LinearLayout.LayoutParams(-1,-2))
        line.setOnClickListener { toggle.performClick() }
        line.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
}

internal fun MainActivity.picker(parent: LinearLayout, title: Int, labels: List<String>, selected: Int,
    viewId: Int, symbol: String="", change: ((Int) -> Unit)?=null): MintSpinner {
    val line=settingLine(parent,symbol)
    label(tr(title),15f,parent=line).layoutParams=LinearLayout.LayoutParams(0,-2,1f)
    val picker=MintSpinner(this,labels,selected,tr(title),compact=true).apply { id=viewId }
    val width=if(resources.configuration.screenWidthDp<360) 111 else 132
    line.addView(picker,LinearLayout.LayoutParams(dp(width),-2))
    line.setOnClickListener { picker.performClick() }
    if(change!=null) watchPicker(picker,selected,change)
    return picker
}

internal fun MainActivity.watchPicker(picker: MintSpinner, selected: Int, change: (Int) -> Unit) {
    settingsPickers.add(picker)
    picker.isSaveEnabled=false
    val generation=uiGeneration
    var last=selected
    picker.onItemSelectedListener=object: AdapterView.OnItemSelectedListener {
        override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        override fun onItemSelected(parent: AdapterView<*>?,view: View?,position: Int,id: Long) {
            if(generation!=uiGeneration || position!=picker.selectedItemPosition || position==last) return
            last=position
            change(position)
        }
    }
}

internal fun MainActivity.saveBar(title: Int=R.string.prefs_save, action: () -> Unit): Button {
    pageActions.visibility=View.VISIBLE
    return button(tr(title),pageActions,primary=true,action=action).apply { id=R.id.settings_save }
}
