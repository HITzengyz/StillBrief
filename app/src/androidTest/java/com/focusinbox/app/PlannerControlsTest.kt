package com.focusinbox.app

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Switch
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlannerControlsTest {
    @Test fun liveWidgetButtonsDriveTheSameTaskAndFollowSetting() {
        val ins=InstrumentationRegistry.getInstrumentation()
        val c=ins.targetContext
        assumeTrue("Use a clean test installation",Store(c).use { it.timer().state=="IDLE" && it.book(null).days.isEmpty() })
        val activity=ins.startActivitySync(Intent(c,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val before=Store(c).use { it.followTasks() }
        fun await(expectation: (Store)->Boolean) {
            val until=SystemClock.elapsedRealtime()+5000
            while(SystemClock.elapsedRealtime()<until) {
                if(Store(c).use(expectation)) return
                SystemClock.sleep(40)
            }
            fail("Planner state did not reach expected value")
        }
        fun click(slot: Int) {
            val book=Store(c).use { it.book() }
            ins.runOnMainSync {
                val view=PlannerWidget.render(c,book,System.currentTimeMillis()).apply(activity,FrameLayout(activity))
                assertTrue(view.findViewById<View>(slot).performClick())
            }
        }
        val today=dayOf()
        try {
            ins.runOnMainSync {
                val nav=activity.findViewById<ViewGroup>(R.id.page_navigation)
                nav.getChildAt(3).performClick()
                val follow=activity.findViewById<Switch>(R.id.task_follow)
                if(!follow.isChecked) follow.performClick()
                nav.getChildAt(0).performClick()
                assertTrue(nav.getChildAt(0).isSelected)
            }
            click(R.id.task_slot0)
            await { it.taskOwned() && it.hasTask() && it.timer().state=="RUNNING" }
            val id=Store(c).use { it.book().current!!.id }
            SystemClock.sleep(550)
            click(R.id.task_slot0)
            await { it.timer().state=="PAUSED" && it.book().current?.running==null }
            SystemClock.sleep(550)
            click(R.id.task_slot0)
            await { it.book().current?.id==id && it.timer().state=="RUNNING" }
            SystemClock.sleep(550)
            click(R.id.task_slot1)
            await { it.timer().state=="IDLE" && !it.hasTask() }
            assertFalse(Store(c).use { it.book().day(dayOf()).logs.single().done })
            assertFalse(activity.isFinishing)
        } finally {
            TimerEngine.rest(c)
            Store(c).use { db ->
                db.followTasks(before)
                db.writableDatabase.delete("meta","name=?",arrayOf("plan/$today"))
            }
            ins.runOnMainSync { activity.finish() }
        }
    }
}
