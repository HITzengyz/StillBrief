package com.focusinbox.app

import android.app.AlertDialog
import android.content.Intent
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class SummaryFlowTest {
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val c get()=ins.targetContext

    private fun select(a: MainActivity,index: Int) {
        ins.waitForIdleSync()
        ins.runOnMainSync {
            val list=a.activeTestDialog().listView
            assertTrue(list.performItemClick(list.getChildAt(index),index,list.adapter.getItemId(index)))
        }
        ins.waitForIdleSync()
    }

    @Test fun sourceOpensSelectedTextFirstThenLinksToRulesAndTemporaryWatch() {
        TimerEngine.rest(c)
        Store(c).use { d ->
            assertTrue(d.clear())
            val time=System.currentTimeMillis()-30_000L
            val msg=Notice(key="lab",pkg="flow",app="Chat",title="Lab",body="Confirm meeting",at=time+20,kind="group")
            val oldWatch=d.focusWatch()
            val real=d.messageRules().map { it.id }.toSet()
            d.startFocus(15,FocusMode.SINGLE,time)
            d.insert(msg.copy(key="other",title="Lunch",body="ExampleLunchReply"))
            d.insert(msg); d.stopFocus(time+40)
            val id=d.batches().single().id
            val original=d.notices(id).last()
            assertTrue(d.transition(id,"QUEUED","DONE","Meeting",ids=original.id.toString()))
            val a=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            try {
                ins.runOnMainSync {
                    a.openSummaries()
                    assertTrue(a.content.findViewById<View>(R.id.summary_source).performLongClick())
                }
                select(a,Feedback.TODAY.ordinal)
                ins.runOnMainSync {
                    val editor=a.activeTestDialog()
                    assertEquals("Lab",editor.findViewById<EditText>(R.id.rule_title_input).text.toString())
                    val preview=editor.findViewById<TextView>(R.id.rule_preview)
                    assertEquals(a.tr(R.string.rule_preview,2,1),preview.text.toString())
                    editor.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
                }
                assertEquals(Feedback.TODAY,d.messageRules().single { it.id !in real }.action)
                ins.runOnMainSync { a.content.findViewById<View>(R.id.summary_details).performClick() }
                ins.waitForIdleSync()
                lateinit var details: AlertDialog
                ins.runOnMainSync {
                    details=a.activeTestDialog()
                    val all=ArrayList<View>()
                    details.window!!.decorView.findViewsWithText(all,"ExampleLunchReply",View.FIND_VIEWS_WITH_TEXT)
                    assertTrue(all.isEmpty())
                    details.findViewById<View>(R.id.summary_more).performClick()
                    details.window!!.decorView.findViewsWithText(all,"ExampleLunchReply",View.FIND_VIEWS_WITH_TEXT)
                    assertTrue(all.isNotEmpty())
                    details.findViewById<View>(R.id.notice_actions).performClick()
                }
                select(a,Feedback.entries.size+1)
                ins.runOnMainSync {
                    assertFalse(details.isShowing)
                    assertEquals("Lab",a.content.findViewById<EditText>(R.id.rule_title_input).text.toString())
                    assertEquals(a.tr(R.string.rule_preview,2,0),a.content.findViewById<TextView>(R.id.rule_preview).text.toString())
                    a.closePage()
                    assertNotNull(a.content.findViewById<View>(R.id.summary_source))
                }
            } finally {
                ins.runOnMainSync { a.finish() }
                d.messageRules().filterNot { it.id in real }.forEach { d.removeRule(it.id) }
                d.saveWatch(oldWatch); d.clear()
            }
        }
    }
}
