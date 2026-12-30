package com.focusinbox.app

import android.app.AlertDialog
import android.app.Dialog
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

@Suppress("UNCHECKED_CAST")
internal fun MainActivity.activeTestDialog(): AlertDialog {
    val field=MainActivity::class.java.getDeclaredField("dialogs").apply { isAccessible=true }
    return (field.get(this) as Set<Dialog>).last { it.isShowing } as AlertDialog
}

class FocusPresetTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext
    private val plan=FocusPreset(0,"Lab",23,FocusMode.LOOP,DeliveryTarget.FEISHU)
    private val note=Notice(key="a",pkg="chat",app="Chat",title="Lab",body="Meet at 3",at=1100,kind="group")

    @Test fun editingDeletingOrRestartingDoesNotRerouteAnActiveLoop() {
        val file="preset-test.db"
        fun db()=Store(c,file,emptySet()) { DeliveryTarget.LOCAL }
        c.deleteDatabase(file)
        try {
            val snapshot=db().use { d ->
                assertEquals(listOf(25,45,35,90),d.presets().map { it.minutes })
                val saved=plan.copy(id=d.savePreset(plan))
                d.bindWidget(7,0,saved.id)
                d.bindWidget(8,25,saved.id)
                d.bindWidget(8,35,2)
                d.startFocus(saved.minutes,saved.mode,1000,saved)
                assertTrue(d.insert(note))
                d.savePreset(saved.copy(target=DeliveryTarget.LOCAL,minutes=90))
                assertEquals(90,d.widgetBindings()[7]!![0]!!.minutes)
                d.removePreset(saved.id)
                assertEquals(setOf(35),d.widgetBindings()[8]!!.keys)
                assertFalse(d.widgetBindings().containsKey(7))
                d.forgetWidgets(intArrayOf(8))
                assertTrue(d.widgetBindings().isEmpty())
                d.pauseFocus(2000)
                saved
            }
            db().use { d ->
                assertEquals(snapshot,d.activePreset())
                val resumed=d.startFocus(5,FocusMode.SINGLE,3000)
                assertEquals(23*60_000L,resumed.interval)
                assertTrue(d.advanceTimer(resumed.token,resumed.end))
                assertEquals(snapshot,d.activePreset())
                assertTrue(d.insert(note.copy(at=resumed.end+100)))
                assertTrue(d.stopFocus(resumed.end+200))
                assertEquals(listOf(DeliveryTarget.FEISHU,DeliveryTarget.FEISHU),d.batches().map { it.target })
                assertNull(d.activePreset())
                assertEquals(DeliveryTarget.LOCAL,d.focusTarget())
                val once=d.preset(1)!!
                val t=d.startFocus(once.minutes,once.mode,resumed.end+300,once)
                d.advanceTimer(t.token,t.end)
                assertNull(d.activePreset())
                assertEquals("IDLE",d.timer().state)
                d.startFocus(5,FocusMode.SINGLE,t.end+10)
                assertTrue(d.insert(note.copy(at=t.end+100)))
                d.stopFocus(t.end+200)
                assertEquals(DeliveryTarget.LOCAL,d.batches().first().target)
            }
        } finally { c.deleteDatabase(file) }
    }

    private fun activity()=ins.startActivitySync(Intent(c,MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity

    @Test fun editFormValidatesMinutesAndDeleteClosesBothDialogs() {
        TimerEngine.rest(c)
        val a=activity()
        var added=0L
        try {
            ins.runOnMainSync {
                a.findViewById<View>(R.id.focus_presets).performClick()
                a.content.findViewById<View>(R.id.preset_add).performClick()
            }
            ins.waitForIdleSync()
            ins.runOnMainSync {
                val form=a.activeTestDialog()
                form.findViewById<EditText>(R.id.preset_name).setText(plan.name)
                val minutes=form.findViewById<EditText>(R.id.preset_minutes)
                minutes.setText("181")
                form.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                assertTrue(form.isShowing); assertNotNull(minutes.error)
                minutes.setText("23")
                form.findViewById<MintSpinner>(R.id.preset_mode).setSelection(plan.mode.ordinal)
                form.findViewById<MintSpinner>(R.id.preset_target).setSelection(plan.target.ordinal)
                form.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                assertFalse(form.isShowing)
            }
            val saved=Store(c).use { it.presets().last() }
            added=saved.id
            assertEquals(plan.copy(id=added),saved)
            ins.runOnMainSync {
                val edit=a.content.findViewsWithTextForPlan(a.tr(R.string.preset_edit)+" · "+plan.name)
                edit.performClick()
            }
            ins.waitForIdleSync()
            lateinit var editForm: AlertDialog
            ins.runOnMainSync {
                editForm=a.activeTestDialog()
                editForm.findViewById<View>(R.id.preset_delete).performClick()
                a.activeTestDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            }
            // AlertDialog posts its confirmation callbacks to the main queue.
            ins.waitForIdleSync()
            ins.runOnMainSync { assertFalse(editForm.isShowing) }
            assertNull(Store(c).use { it.preset(added) })
        } finally {
            if(added!=0L) Store(c).use { it.removePreset(added) }
            ins.runOnMainSync { a.finish() }
        }
    }
    private fun View.findViewsWithTextForPlan(description: String): View {
        val buttons=ArrayList<View>()
        findViewsWithText(buttons,description,View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        return buttons.last { it.id==R.id.preset_edit }
    }

    private fun await(condition: ()->Boolean) {
        val deadline=SystemClock.uptimeMillis()+8_000
        while(SystemClock.uptimeMillis()<deadline) {
            if(condition()) return
            SystemClock.sleep(80)
        }
        fail("Widget did not reach its expected state")
    }

    @Test fun twoCompactWidgetsAndAQuickButtonStartTheirOwnPlansAndRejectStaleRoutes() = withWidgetListener {
        val s=Settings(c); val saved=s.snapshot(); val minutes=s.minutes; val mode=s.focusMode
        TimerEngine.rest(c); Store(c).use { it.clear() }
        s.saveBasic(saved.ai.provider,"test-only","https://open.feishu.cn/open-apis/bot/v2/hook/test-only",true,DeliveryTarget.FEISHU)
        val a=activity()
        val host=AppWidgetHost(c,2742)
        val manager=AppWidgetManager.getInstance(c)
        val ids=mutableListOf<Int>()
        val plans=mutableListOf<FocusPreset>()
        val displays=mutableListOf<AppWidgetHostView>()
        val marker=LinearLayout(a).apply { orientation=LinearLayout.VERTICAL }
        try {
            ins.uiAutomation.adoptShellPermissionIdentity("android.permission.BIND_APPWIDGET")
            ins.runOnMainSync { a.setContentView(marker) }
            listOf(23,41,57).forEachIndexed { index,time ->
                val cls=if(index==2) FocusQuickWidget::class.java else FocusCompactWidget::class.java
                val info=manager.installedProviders.first { it.provider==ComponentName(c,cls) }
                val id=host.allocateAppWidgetId(); ids.add(id)
                assertTrue(manager.bindAppWidgetIdIfAllowed(id,info.provider))
                val p=plan.copy(name="P$time",minutes=time)
                Store(c).use { d ->
                    val stored=p.copy(id=d.savePreset(p))
                    plans.add(stored); d.bindWidget(id,if(index==2) 35 else 0,stored.id)
                }
                ins.runOnMainSync {
                    val view=host.createView(a,id,info)
                    marker.addView(view,LinearLayout.LayoutParams(a.dp(210),a.dp(90)))
                    displays.add(view)
                }
            }
            ins.runOnMainSync { host.startListening() }
            val token=Store(c).use { it.timer().token }
            FocusWidgets.perform(c,WidgetAction.START,token,ids.first(),plans[1].actionKey)
            assertEquals("IDLE",Store(c).use { it.timer().state })
            FocusWidgets.updateAll(c)
            plans.forEachIndexed { index,p ->
                val display=displays[index]
                val label=if(index==2) R.id.widget_preset_35 else R.id.widget_status
                val button=if(index==2) label else R.id.widget_primary
                await {
                    var ok=false
                    ins.runOnMainSync {
                        ok=display.findViewById<TextView>(label)?.let { it.isShown && it.text==p.name }==true &&
                            display.findViewById<View>(button)?.hasOnClickListeners()==true
                    }
                    ok
                }
                ins.runOnMainSync { assertTrue(display.findViewById<View>(button).performClick()) }
                await { Store(c).use { it.timer().state=="RUNNING" && it.activePreset()==p } }
                assertEquals(p.minutes*60_000L,Store(c).use { it.timer().interval })
                assertTrue(marker.isAttachedToWindow)
                assertEquals(minutes,s.minutes); assertEquals(mode,s.focusMode)
                FocusWidgets.updateAll(c)
                await { displays[2].findViewById<View>(R.id.widget_quick_active)?.visibility==View.VISIBLE }
                TimerEngine.rest(c); FocusWidgets.updateAll(c)
            }
        } finally {
            host.stopListening(); ids.forEach { host.deleteAppWidgetId(it) }; host.deleteHost()
            ins.uiAutomation.dropShellPermissionIdentity()
            TimerEngine.rest(c)
            Store(c).use { d -> plans.forEach { d.removePreset(it.id) } }
            s.saveBasic(saved.ai.provider,saved.ai.key,saved.webhook,saved.enabled,saved.target)
            ins.runOnMainSync { a.finish() }
        }
    }
}
