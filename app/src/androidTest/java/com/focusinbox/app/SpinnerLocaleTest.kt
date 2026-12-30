package com.focusinbox.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.SpinnerAdapter
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SpinnerLocaleTest {
    private val instrumentation get()=InstrumentationRegistry.getInstrumentation()
    private lateinit var activity: MainActivity
    private lateinit var originalLanguage: UiLanguage
    private var automationFlags=0
    @Before fun launch() {
        originalLanguage=LocaleHelper.current(instrumentation.targetContext)
        val info=instrumentation.uiAutomation.serviceInfo; automationFlags=info.flags
        info.flags=info.flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS; instrumentation.uiAutomation.serviceInfo=info
        activity=instrumentation.startActivitySync(Intent(instrumentation.targetContext,MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        instrumentation.waitForIdleSync()
    }
    @After fun close() {
        onMain { LocaleHelper.change(activity,originalLanguage); if(!activity.isDestroyed) activity.finish() }
        val info=instrumentation.uiAutomation.serviceInfo; info.flags=automationFlags; instrumentation.uiAutomation.serviceInfo=info
        instrumentation.waitForIdleSync()
    }
    @Suppress("UNCHECKED_CAST") private fun <T> onMain(action: ()->T): T {
        var result: T?=null; var error: Throwable?=null
        instrumentation.runOnMainSync { try { result=action() } catch(t: Throwable) { error=t } }
        error?.let { throw it }; return result as T
    }
    private fun await(condition: ()->Boolean) {
        val end=SystemClock.uptimeMillis()+4000
        while(!condition() && SystemClock.uptimeMillis()<end) SystemClock.sleep(25)
        assertTrue("UI did not settle",condition())
    }
    private fun views(view: View): Sequence<View> = sequence {
        yield(view); if(view is ViewGroup) for(index in 0 until view.childCount) yieldAll(views(view.getChildAt(index)))
    }
    private fun content(): ViewGroup { val host=activity.findViewById<FrameLayout>(R.id.page_host); return host.getChildAt(host.childCount-1) as ViewGroup }
    private fun languagePicker()=activity.findViewById<MintSpinner>(R.id.language_picker)
    private fun edit(label: Int)=views(content()).filterIsInstance<EditText>().first { it.contentDescription==activity.getString(label) }
    private fun scroll()=views(content()).filterIsInstance<ScrollView>().first()
    private fun openSettings() {
        onMain { (activity.findViewById<ViewGroup>(R.id.page_navigation).getChildAt(2) as Button).performClick() }
        await { onMain { val host=activity.findViewById<FrameLayout>(R.id.page_host); host.childCount==1 && host.getChildAt(0).alpha==1f } }
    }
    private fun chooseLanguage(language: UiLanguage) {
        onMain { languagePicker().setSelection(UiLanguage.entries.indexOf(language),false) }
        await { onMain { activity.resources.configuration.locales[0].language==language.tag && Settings(activity).language==language } }
    }
    private fun activeNode(id: String): AccessibilityNodeInfo?=instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(id)?.firstOrNull()
    private fun awaitNode(id: String): AccessibilityNodeInfo {
        val end=SystemClock.uptimeMillis()+3000
        while(SystemClock.uptimeMillis()<end) { activeNode(id)?.let { return it }; SystemClock.sleep(30) }
        throw AssertionError("Missing control: $id")
    }
    @Test fun allSettingsSpinnersUseAppColorsAndDoNotStyleMeasurementParents() {
        openSettings()
        fun verify(count: Int)=onMain {
            val palette=Palette(activity)
            val all=views(content()).filterIsInstance<Spinner>().toList(); assertEquals(count,all.size); assertTrue(all.all { it is MintSpinner })
            all.forEach { spinner ->
                assertEquals(Spinner::class.java.name,spinner.createAccessibilityNodeInfo().className.toString())
                val adapter=spinner.adapter as SpinnerAdapter
                assertTrue(adapter.getView(0,null,FrameLayout(activity)) is LinearLayout)
                val popup=ListView(activity).apply { layout(0,0,400,200) }
                val row=adapter.getDropDownView(spinner.selectedItemPosition,null,popup)
                assertTrue(row is TextView); assertTrue(popup.clipToOutline)
                row.isPressed=true
                assertEquals(palette.ripple,(row.background.current as ColorDrawable).color)
                row.isPressed=false; row.isActivated=true
                assertEquals(palette.selected,(row.background.current as ColorDrawable).color)
                popup.selector.state=intArrayOf(android.R.attr.state_pressed)
                assertEquals(palette.ripple,(popup.selector.current as ColorDrawable).color)
                // Drawing sets the new background bounds, just as the attached popup does.
                val bitmap=Bitmap.createBitmap(400,200,Bitmap.Config.ARGB_8888)
                popup.draw(Canvas(bitmap)); bitmap.recycle()
                val outline=Outline(); popup.outlineProvider.getOutline(popup,outline); assertTrue(outline.radius>0f)
                val attributes=spinner.popupContext.obtainStyledAttributes(intArrayOf(android.R.attr.colorControlHighlight))
                try { assertEquals(palette.ripple,attributes.getColor(0,Color.MAGENTA)) } finally { attributes.recycle() }
                val temporary=FrameLayout(activity); val sentinel=ColorDrawable(Color.RED); temporary.background=sentinel
                adapter.getDropDownView(0,null,temporary)
                assertSame(sentinel,temporary.background); assertFalse(temporary.clipToOutline)
            }
        }
        verify(2)
        activity.openSection(R.id.settings_ai)
        verify(1)
        onMain {
            val spinner=activity.findViewById<MintSpinner>(R.id.provider_select)
            val adapter=spinner.adapter as SpinnerAdapter
            for(p in Provider.entries) {
                val option=adapter.getDropDownView(p.ordinal,null,ListView(activity)) as TextView
                assertEquals(p.title,option.text.toString())
                assertNotNull(option.compoundDrawablesRelative[0])
            }
        }
        activity.backFromSection(); activity.openSection(R.id.settings_filters)
        verify(2)
    }
    @Test fun languageSwitchKeepsWindowDraftsPageAndScrollAndIgnoresStaleSelection() {
        openSettings(); chooseLanguage(UiLanguage.CHINESE)
        val before=instrumentation.targetContext.getSharedPreferences("settings",0).all.filterKeys { it!="language" }
        val window=activity.window
        fun fields(vararg labels: Int)=labels.map { edit(it) }
        activity.openSection(R.id.settings_ai)
        onMain { activity.findViewById<Spinner>(R.id.provider_select).setSelection(1,false) }
        instrumentation.waitForIdleSync()
        onMain {
            activity.findViewById<EditText>(R.id.api_key_input).setText("unsaved-locale-key")
            val toggle=activity.findViewById<Button>(R.id.advanced_toggle)
            assertEquals(activity.getString(R.string.advanced_expand),toggle.contentDescription)
            toggle.performClick()
            assertEquals(activity.getString(R.string.advanced_collapse),toggle.contentDescription)
            edit(R.string.endpoint_label).setText("https://example.com/draft")
            edit(R.string.model_label).setText("draft-model")
        }
        activity.backFromSection()
        activity.openSection(R.id.settings_delivery)
        onMain {
            activity.findViewById<View>(R.id.delivery_feishu_option).performClick()
            edit(R.string.prefs_remote_hook).setText("https://open.feishu.cn/open-apis/bot/v2/hook/draft")
            edit(R.string.prefs_remote_sign).setText("draft-sign")
        }
        activity.backFromSection(); activity.openSection(R.id.settings_filters)
        onMain { edit(R.string.prefs_filter_prompt).setText("保留我的草稿") }
        activity.backFromSection()
        val stalePicker=onMain { languagePicker() }
        val staleListener=stalePicker.onItemSelectedListener
        val y=onMain { scroll().scrollTo(0,120); scroll().scrollY }
        chooseLanguage(UiLanguage.ENGLISH)
        await { onMain { scroll().scrollY==y } }
        onMain {
            assertFalse(activity.isDestroyed); assertSame(window,activity.window)
            assertEquals("Settings",(activity.findViewById<ViewGroup>(R.id.page_header).getChildAt(0) as TextView).text.toString())
            val nav=activity.findViewById<ViewGroup>(R.id.page_navigation)
            assertEquals("Settings",(nav.getChildAt(2) as Button).text.toString()); assertTrue(nav.getChildAt(2).isSelected)
            assertNull(stalePicker.onItemSelectedListener)
            staleListener?.onItemSelected(stalePicker,null,0,0)
            assertEquals(UiLanguage.ENGLISH,Settings(activity).language)
        }
        activity.openSection(R.id.settings_ai)
        onMain {
            assertEquals(1,activity.findViewById<Spinner>(R.id.provider_select).selectedItemPosition)
            assertEquals("unsaved-locale-key",activity.findViewById<EditText>(R.id.api_key_input).text.toString())
            assertEquals(View.VISIBLE,activity.findViewById<View>(R.id.advanced_fields).visibility)
            assertEquals(listOf("https://example.com/draft","draft-model"),
                fields(R.string.endpoint_label,R.string.model_label).map { it.text.toString() })
        }
        activity.backFromSection(); activity.openSection(R.id.settings_delivery)
        onMain {
            assertTrue(activity.findViewById<View>(R.id.delivery_feishu_option).isSelected)
            assertEquals(listOf("https://open.feishu.cn/open-apis/bot/v2/hook/draft","draft-sign"),
                fields(R.string.prefs_remote_hook,R.string.prefs_remote_sign).map { it.text.toString() })
        }
        activity.backFromSection(); activity.openSection(R.id.settings_filters)
        onMain { assertEquals("保留我的草稿",edit(R.string.prefs_filter_prompt).text.toString()) }
        assertEquals(before,instrumentation.targetContext.getSharedPreferences("settings",0).all.filterKeys { it!="language" })
    }
    @Test fun systemLocaleChangeUpdatesRealDialogResourcesAndClosesOwnedDialogs() {
        Assume.assumeTrue(Build.VERSION.SDK_INT>=33)
        openSettings(); chooseLanguage(UiLanguage.ENGLISH)
        val window=onMain { activity.window }
        onMain { (activity.findViewById<ViewGroup>(R.id.page_navigation).getChildAt(0) as Button).performClick() }
        instrumentation.waitForIdleSync()
        val needsChoice=Store(instrumentation.targetContext).use { it.timer().state in setOf("RUNNING","PAUSED") }
        onMain { activity.findViewById<View>(R.id.focus_clock).performClick() }
        if(needsChoice) {
            val title=activity.getString(R.string.duration_next_only)
            await { instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(title)?.isNotEmpty()==true }
            instrumentation.uiAutomation.rootInActiveWindow.findAccessibilityNodeInfosByText(title).first().performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        val dial=awaitNode("${instrumentation.targetContext.packageName}:id/duration_dial")
        assertTrue(dial.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        val exactTitle=onMain { activity.getString(R.string.duration_exact_title) }
        await { instrumentation.uiAutomation.rootInActiveWindow?.findAccessibilityNodeInfosByText(exactTitle)?.isNotEmpty()==true }
        assertEquals("Enter exact minutes",exactTitle)
        onMain { LocaleHelper.change(activity,UiLanguage.CHINESE) }
        await { onMain { activity.resources.configuration.locales[0].language=="zh" && (activity.findViewById<ViewGroup>(R.id.page_header).getChildAt(0) as TextView).text.toString()=="息间" } }
        onMain {
            assertSame(window,activity.window); assertFalse(activity.isDestroyed)
            assertEquals("专注",(activity.findViewById<ViewGroup>(R.id.page_navigation).getChildAt(0) as Button).text.toString())
        }
        instrumentation.waitForIdleSync()
        assertNull(activeNode("${instrumentation.targetContext.packageName}:id/duration_exact_input"))
        assertNull(activeNode("${instrumentation.targetContext.packageName}:id/duration_dial"))
        // Even a same-language configuration callback refreshes resource density/configuration.
        onMain {
            val update=Configuration(activity.resources.configuration).apply { densityDpi+=1 }
            activity.onConfigurationChanged(update)
            assertEquals(update.densityDpi,activity.resources.configuration.densityDpi)
        }
    }
}
