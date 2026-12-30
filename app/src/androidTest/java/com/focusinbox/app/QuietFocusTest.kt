package com.focusinbox.app

import android.content.Intent
import android.view.View
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class QuietFocusTest {
    @Test fun liveCountsStayBehindDetailsAndOpeningThemDoesNotTouchTimer() {
        val ins=InstrumentationRegistry.getInstrumentation()
        val c=ins.targetContext
        TimerEngine.rest(c)
        TimerEngine.start(c)
        val a=ins.startActivitySync(Intent(c,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        try {
            val before=Store(c).use { it.timer() }
            ins.runOnMainSync {
                assertEquals(View.GONE,a.findViewById<View>(R.id.focus_details).visibility)
                assertEquals(View.GONE,a.findViewById<View>(R.id.focus_stop).visibility)
                assertNotEquals(a.getString(R.string.design_tap_duration),a.findViewById<TextView>(R.id.focus_check_at).text)
                val toggle=a.findViewById<View>(R.id.focus_details_toggle)
                toggle.performClick()
                assertEquals(View.VISIBLE,a.findViewById<View>(R.id.focus_details).visibility)
                assertEquals(View.VISIBLE,a.findViewById<View>(R.id.focus_stop).visibility)
                toggle.performClick()
                assertEquals(View.GONE,a.findViewById<View>(R.id.focus_details).visibility)
            }
            assertEquals(before,Store(c).use { it.timer() })
        } finally {
            ins.runOnMainSync { a.finish() }
            TimerEngine.rest(c)
        }
    }
}
