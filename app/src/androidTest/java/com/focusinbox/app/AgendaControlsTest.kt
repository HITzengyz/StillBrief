package com.focusinbox.app

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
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
class AgendaControlsTest {
    private val ins=InstrumentationRegistry.getInstrumentation()
    private val c=ins.targetContext

    @Test fun scheduleZoomAndWidgetControlsRequireNoActivityLaunch() {
        val now=System.currentTimeMillis()
        val k=dayOf(now)
        val minute=((now-k.zero())/60000).toInt()
        assumeTrue(Store(c).use { !it.hasTask() && it.book(null).days.isEmpty() && !it.autoAgenda() && !it.followTasks() })
        val slot=Slot("thesis",(minute-20).coerceAtLeast(0),(minute+40).coerceAtMost(1440))
        val activity=ins.startActivitySync(Intent(c,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        fun click(id:Int):View {
            val v=Store(c).use { db ->
                val time=System.currentTimeMillis()
                AgendaWidget.render(c,db.book(),db.agenda(time),time)
            }
            lateinit var result:View
            ins.runOnMainSync { result=v.apply(activity,FrameLayout(activity)).findViewById(id); assertTrue(result.performClick()) }
            return result
        }
        fun waitFor(condition:()->Boolean) {
            val end=SystemClock.elapsedRealtime()+5000
            while(!condition() && SystemClock.elapsedRealtime()<end) SystemClock.sleep(50)
            assertTrue(condition())
        }
        try {
            assertTrue(Store(c).use { it.replacePlan(k,emptyList(),listOf(slot)) })
            TimerEngine.agendaChanged(c)
            ins.runOnMainSync {
                activity.show(2)
                val auto=activity.findViewById<Switch>(R.id.ag_auto)
                assertFalse(auto.isChecked)
                auto.performClick()
                assertTrue(Store(c).use { it.autoAgenda() && !it.hasTask() })
                auto.performClick()
                activity.show(TODAY_PAGE,true)
            }
            ins.waitForIdleSync()
            ins.runOnMainSync {
                val axis=activity.findViewById<AgendaTimeline>(R.id.ag_timeline)
                assertTrue(axis.height>0)
                val initial=activity.planner.hourHeight
                val down=SystemClock.uptimeMillis()
                fun send(action:Int,n:Int,span:Float,dt:Long) {
                    val coords=Array(n) { i -> MotionEvent.PointerCoords().apply {
                        x=axis.width*.5f; y=axis.height*.5f+(if(i==0) -span else span)
                        pressure=1f;size=.1f
                    } }
                    val props=Array(n) { i -> MotionEvent.PointerProperties().apply { id=i;toolType=MotionEvent.TOOL_TYPE_FINGER } }
                    val e=MotionEvent.obtain(down,down+dt,action,n,props,coords,0,0,1f,1f,0,0,android.view.InputDevice.SOURCE_TOUCHSCREEN,0)
                    axis.dispatchTouchEvent(e);e.recycle()
                }
                send(MotionEvent.ACTION_DOWN,1,96f,0)
                send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),2,96f,20)
                send(MotionEvent.ACTION_MOVE,2,155f,48)
                send(MotionEvent.ACTION_MOVE,2,235f,75)
                send(MotionEvent.ACTION_CANCEL,2,235f,100)
                assertTrue("pinch zoom",activity.planner.hourHeight>initial)
                activity.findViewById<View>(R.id.ag_budget).performClick()
                assertNull(activity.findViewById<View>(R.id.ag_timeline))
                activity.findViewById<View>(R.id.ag_schedule).performClick()
            }
            val stale=click(R.id.agenda_start)
            waitFor { Store(c).use { it.book().current?.project=="thesis" } }
            click(R.id.agenda_start)
            waitFor { Store(c).use { it.hasTask() && it.book().current?.running==null } }
            SystemClock.sleep(550)
            click(R.id.agenda_start)
            waitFor { Store(c).use { it.book().current?.running!=null } }
            SystemClock.sleep(550)
            click(R.id.agenda_finish)
            waitFor { Store(c).use { !it.hasTask() } }
            assertTrue(Store(c).use { it.replacePlan(k,listOf(slot),emptyList()) })
            ins.runOnMainSync { stale.performClick() }
            SystemClock.sleep(400)
            assertFalse(Store(c).use { it.hasTask() })
            ins.runOnMainSync {
                assertTrue(activity.findViewById<ViewGroup>(R.id.page_navigation).getChildAt(0).isSelected)
                assertFalse(activity.isFinishing)
            }
        } finally {
            Store(c).use { db ->
                db.autoAgenda(false)
                db.writableDatabase.delete("meta","name IN (?,?)",arrayOf("plan/"+k,"taskDay"))
            }
            TimerEngine.agendaChanged(c)
            ins.runOnMainSync { activity.finish() }
        }
    }
}
