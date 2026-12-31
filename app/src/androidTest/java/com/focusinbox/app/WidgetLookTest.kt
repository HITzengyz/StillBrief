package com.focusinbox.app

import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class WidgetLookTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext
    @Test fun aLauncherCanReuseEachSizeAcrossStylesAndStillShowFailures() {
        val time=1000000L
        val normal=WidgetState("RUNNING",12,time+900000,0,30,true,4,false,true,"DONE",completed=2)
        ins.runOnMainSync {
            for(shape in WidgetShape.entries) {
                fun views(style: WidgetStyle,panel: WidgetPanel=WidgetPanel.THEME,state: WidgetState=normal)=when(shape) {
                    WidgetShape.COMPACT -> FocusWidgets.renderCompact(c,88,state,time,look=WidgetLook(style,panel))
                    WidgetShape.TODAY -> FocusWidgets.render(c,88,true,state,time,look=WidgetLook(style,panel),today=TodayText("阅读","15:00"))
                    WidgetShape.QUICK -> FocusWidgets.renderQuick(c,88,state,time,look=WidgetLook(style,panel))
                    else -> FocusWidgets.render(c,88,shape==WidgetShape.WIDE,state,time,look=WidgetLook(style,panel))
                }
                val root=views(WidgetStyle.INFO).apply(c,FrameLayout(c))
                val status=root.findViewById<TextView>(R.id.widget_status)
                val action=root.findViewById<Button>(R.id.widget_primary)
                val progress=root.findViewById<ProgressBar>(R.id.widget_progress)
                assertTrue(status.text.contains("3"))
                val title=action.text.toString()
                val timeText=root.findViewById<TextView>(R.id.widget_time_static)
                val original=timeText.text.toString()
                val color=timeText.currentTextColor
                views(WidgetStyle.PROGRESS,WidgetPanel.GLASS).reapply(c,root)
                assertEquals(View.VISIBLE,progress.visibility)
                assertEquals(500,progress.progress)
                views(WidgetStyle.MINIMAL,WidgetPanel.CLEAR).reapply(c,root)
                assertEquals(View.GONE,progress.visibility)
                assertEquals(View.GONE,status.visibility)
                assertEquals("",action.text.toString())
                assertTrue(action.contentDescription.isNotBlank() && action.hasOnClickListeners())
                assertEquals(original,timeText.text.toString())
                views(WidgetStyle.MINIMAL,WidgetPanel.SOLID,normal.copy(lastState="SEND_FAILED")).reapply(c,root)
                assertEquals(View.VISIBLE,status.visibility)
                assertTrue(status.text.isNotEmpty())
                views(WidgetStyle.INFO).reapply(c,root)
                assertEquals(title,action.text.toString())
                assertEquals(color,timeText.currentTextColor)
                assertEquals(original,timeText.text.toString())
            }
        }
    }
    @Test fun perWidgetStyleOverridesDefaultUntilReset() {
        val key=87654321
        try {
            val original=WidgetLook.read(c)
            val custom=WidgetLook(WidgetStyle.PROGRESS,WidgetPanel.GLASS)
            custom.save(c,key)
            assertEquals(custom,WidgetLook.read(c,key))
            assertEquals(original,WidgetLook.read(c))
            WidgetLook.reset(c,key)
            assertEquals(original,WidgetLook.read(c,key))
        } finally { WidgetLook.reset(c,key) }
    }
}
