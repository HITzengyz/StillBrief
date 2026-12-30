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
    @Test fun pairFromDesktopCamera() {
        val ins=InstrumentationRegistry.getInstrumentation()
        val c=ins.targetContext
        val origin=InstrumentationRegistry.getArguments().getString("qrOrigin").orEmpty()
        assumeTrue(c.packageName.endsWith(".qrqa") && origin.matches(Regex("https://127[.]0[.]0[.]1:[0-9]+")))
        check(!Settings(c).paired)
        val forged=org.json.JSONObject().put("url",origin).put("code","x".repeat(43)).put("sha256","0".repeat(64))
        try {
            PairInvitation("stillbrief:pair:1:"+forged).claim()
            fail("Unexpected certificate accepted")
        } catch(_:javax.net.ssl.SSLHandshakeException) {
            assertFalse(Settings(c).paired)
        }
        val activity=ins.startActivitySync(Intent(c,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        fun find(v:View):View? {
            if(v is TextView && v.text==activity.getString(R.string.sync_scan)) return v.parent as View
            if(v is ViewGroup) for(i in 0 until v.childCount) find(v.getChildAt(i))?.let {return it}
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
        ins.runOnMainSync {
            activity.show(SYNC_PAGE)
            assertTrue(checkNotNull(find(activity.window.decorView)).performClick())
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
    }
}
