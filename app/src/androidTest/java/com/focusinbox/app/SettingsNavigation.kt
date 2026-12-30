package com.focusinbox.app

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.test.platform.app.InstrumentationRegistry

/** Use the same entry/return path as the user. Avoid grabbing a fading-out field. */
internal fun MainActivity.openSection(id: Int) = changeSection { findViewById<View>(id).performClick() }
internal fun MainActivity.backFromSection() = changeSection { findViewById<ViewGroup>(R.id.page_header).getChildAt(0).performClick() }
internal fun MainActivity.changeSection(click: () -> Unit) {
    val instrumentation=InstrumentationRegistry.getInstrumentation()
    instrumentation.runOnMainSync { click() }
    val deadline=SystemClock.uptimeMillis()+4000
    while(SystemClock.uptimeMillis()<deadline) {
        instrumentation.waitForIdleSync()
        var settled=false
        instrumentation.runOnMainSync {
            val host=findViewById<ViewGroup>(R.id.page_host)
            settled=host.childCount==1 && host.getChildAt(0).let { it.isLaidOut && it.alpha==1f }
        }
        if(settled) return
        SystemClock.sleep(20)
    }
    throw AssertionError("Page transition did not settle")
}
