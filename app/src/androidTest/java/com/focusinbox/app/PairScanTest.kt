package com.focusinbox.app

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.LocalDate

/** Opt-in test. A virtual camera shows the desktop test window's QR, never a real profile. */
class PairScanTest {
    @Test fun pairFromDesktopCamera() = pair(false)
    @Test fun pairFromDesktopLink() = pair(true)

    private fun pair(link:Boolean) {
        val ins=InstrumentationRegistry.getInstrumentation()
        val c=ins.targetContext
        val origin=InstrumentationRegistry.getArguments().getString("qrOrigin").orEmpty()
        assumeTrue(c.packageName.endsWith(".qrqa") && origin.matches(Regex("https://127[.]0[.]0[.]1:[0-9]+")))
        val file=java.io.File(c.filesDir,"invite-test.txt")
        if(link) assumeTrue(file.isFile)
        check(!Settings(c).paired)
        val forged=org.json.JSONObject().put("url",origin).put("code","x".repeat(43)).put("sha256","0".repeat(64))
        try {
            PairInvitation("stillbrief:pair:1:"+forged).claim()
            fail("Unexpected certificate accepted")
        } catch(_:javax.net.ssl.SSLHandshakeException) {
            assertFalse(Settings(c).paired)
        }
        val paste=link && InstrumentationRegistry.getArguments().getString("paste")=="yes"
        val launch=if(link && !paste) {
            val text=file.readText()
            check(PairInvitation.fromLink(text)?.origin==origin)
            Intent(Intent.ACTION_VIEW,android.net.Uri.parse(text)).setPackage(c.packageName)
        } else Intent(c,MainActivity::class.java)
        val activity=ins.startActivitySync(launch
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        fun find(v:View,id:Int):View? {
            if(v is TextView && v.text==activity.getString(id)) return v.parent as View
            if(v is ViewGroup) for(i in 0 until v.childCount) find(v.getChildAt(i),id)?.let {return it}
            return null
        }
        fun await(stage:String, condition:()->Boolean) {
            val end=SystemClock.elapsedRealtime()+25000
            while(SystemClock.elapsedRealtime()<end) {
                if(condition())return
                SystemClock.sleep(200)
            }
            fail(stage)
        }
        if(!link || paste) ins.runOnMainSync {
            activity.show(SYNC_PAGE)
            if(paste) c.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(
                android.content.ClipData.newPlainText("loopback",file.readText()))
            val target=if(paste) R.string.sync_paste_link else R.string.sync_scan
            assertTrue(checkNotNull(find(activity.window.decorView,target)).performClick())
        }
        await("Scan confirmation") {
            val root=ins.uiAutomation.rootInActiveWindow ?: return@await false
            if(root.findAccessibilityNodeInfosByText(origin).isEmpty()) return@await false
            root.findAccessibilityNodeInfosByText(activity.getString(R.string.sync_enable))
                .any { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        }
        await("Credential saved") { Settings(c).paired }
        assertEquals(origin, PlanRemote(Settings(c).planProfile).origin)
        await("Test plan downloaded") {
            Store(c).use { it.book(null).day(LocalDate.parse("2027-03-01")).slots.any { slot->slot.title=="扫码测试" } }
        }
        if(link) {
            val clipboard=c.getSystemService(android.content.ClipboardManager::class.java)
            ins.runOnMainSync {
                activity.show(SYNC_PAGE)
                checkNotNull(find(activity.window.decorView,R.string.sync_copy_link)).performClick()
            }
            await("New link on phone") {
                val text=clipboard.primaryClip?.getItemAt(0)?.text?.toString() ?: return@await false
                if(PairInvitation.fromLink(text)?.origin!=origin || text==file.readText()) return@await false
                file.writeText(text)
                true
            }
        }
    }
}
