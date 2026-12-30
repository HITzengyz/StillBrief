package com.focusinbox.app

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Switch
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VerificationCodeUiTest {
    @Test fun feishuOnlySwitchSavesIndependentlyOfAi() {
        val ins=InstrumentationRegistry.getInstrumentation(); val c=ins.targetContext; val s=Settings(c)
        val previous=s.snapshot(); val previousCodes=s.forwardCodes; val previousLanguage=s.language
        s.saveBasic(s.provider,"","https://open.feishu.cn/open-apis/bot/v2/hook/example",false,DeliveryTarget.FEISHU,false)
        val a=ins.startActivitySync(Intent(c,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        fun views(v: View): Sequence<View> = sequence { yield(v); if(v is ViewGroup) for(i in 0 until v.childCount) yieldAll(views(v.getChildAt(i))) }
        fun codeSwitch()=views(a.window.decorView).filterIsInstance<Switch>().first { it.text==a.getString(R.string.codes_enable) }
        fun accept() {
            val end=SystemClock.uptimeMillis()+3000
            while(SystemClock.uptimeMillis()<end) {
                val accepted=ins.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(c.getString(R.string.prefs_codes_on))
                    ?.any { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }==true
                if(accepted) { ins.waitForIdleSync(); return }
                SystemClock.sleep(30)
            }
            fail("Consent not shown")
        }
        try {
            a.changeSection { a.findViewById<ViewGroup>(R.id.page_navigation).getChildAt(2).performClick() }
            ins.runOnMainSync { codeSwitch().performClick() }
            assertFalse(s.codesActive)
            accept()
            assertTrue(s.codesActive); assertFalse(s.enabled)
            a.openSection(R.id.settings_delivery)
            ins.runOnMainSync { a.findViewById<View>(R.id.delivery_local_option).performClick() }
            ins.waitForIdleSync()
            assertTrue(s.codesActive)
            a.openSection(R.id.settings_save)
            ins.runOnMainSync { assertNull(a.findViewById<Switch>(R.id.code_switch)) }
            assertFalse(s.codesActive); assertTrue(s.forwardCodes)
        } finally {
            ins.runOnMainSync { a.finish() }
            s.saveBasic(previous.ai.provider,previous.ai.key,previous.webhook,previous.enabled,previous.target,previousCodes)
            s.language=previousLanguage
        }
    }
}
