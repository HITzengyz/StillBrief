package com.focusinbox.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.io.IOException
import java.net.URL
import java.security.GeneralSecurityException

/** A broken key must stay distinguishable from a deliberately blank field. */
internal fun <T> readCredential(read: () -> T): T? = try { read() }
    catch(_: GeneralSecurityException) { null }
    catch(_: IOException) { null }
    catch(_: IllegalArgumentException) { null }
    catch(_: java.security.ProviderException) { null }

internal fun MainActivity.testCaption(stamp: TestStamp?, analysis: Boolean): String {
    if(stamp==null) return tr(R.string.prefs_unchecked)
    val english=settings.language==UiLanguage.ENGLISH
    val whenTested=java.text.SimpleDateFormat(if(english) "MMM d, HH:mm" else "M月d日 HH:mm",
        java.util.Locale.forLanguageTag(settings.language.tag)).format(java.util.Date(stamp.at))
    val state=if(stamp.passed) tr(if(analysis) R.string.prefs_ai_ok else R.string.prefs_delivery_ok)
              else LocaleHelper.renderError(this,stamp.error)
    return tr(R.string.prefs_test_time,state,whenTested)
}

internal fun MainActivity.testLabel(parent: LinearLayout): TextView = label("",13f,parent=parent).apply {
    id=R.id.test_output; accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
    visibility=View.GONE
}

internal fun MainActivity.showTest(view: TextView, stamp: TestStamp?, analysis: Boolean) {
    view.visibility=if(stamp==null) View.GONE else View.VISIBLE
    view.text=testCaption(stamp,analysis)
    view.setTextColor(availabilityColor(stamp?.passed))
}

/** Do not read a single real notification, inherit an in-progress round or retry a test. */
internal fun MainActivity.confirmTest(mode: TestMode, config: RunConfig, trigger: Button, done: (TestResult) -> Unit) {
    if(activeCheck!=null) return
    val prompt=when(mode) {
        TestMode.ANALYSIS -> tr(R.string.prefs_test_ai_prompt,URL(config.ai.endpoint).host)
        TestMode.REMINDER -> tr(R.string.prefs_test_send_prompt)
        TestMode.BOTH -> tr(R.string.prefs_test_prompt,URL(config.ai.endpoint).host,
            tr(if(config.target==DeliveryTarget.LOCAL) R.string.prefs_test_local else R.string.prefs_test_remote))
    }
    val title=trigger.text
    val generation=uiGeneration
    alert().setTitle(title).setMessage(prompt).setNegativeButton(tr(R.string.cancel),null)
        .setPositiveButton(tr(R.string.prefs_test_go)) { _,_ ->
            if(generation!=uiGeneration || activeCheck!=null) return@setPositiveButton
            trigger.isEnabled=false; trigger.text=tr(R.string.prefs_test_in_progress)
            val app=applicationContext
            val worker=Thread({
                val result=SettingsCheck.run(mode,config,Network::analyze,{ route,message ->
                    if(route.target==DeliveryTarget.LOCAL) LocalNotifier.post(app,null,message,route.ai.language)
                    else {
                        // A bot test can arrive in the Feishu notification feed during focus.
                        app.getSharedPreferences("testEchoes",Context.MODE_PRIVATE).edit()
                            .putString(mode.name,message).apply()
                        Network.send(route,message)
                    }
                },{ !Thread.currentThread().isInterrupted })
                runOnUiThread {
                    if(!isDestroyed && !isFinishing && uiGeneration==generation) {
                        activeCheck=null
                        trigger.isEnabled=true; trigger.text=title
                        done(result)
                    }
                }
            },"StillBrief-check")
            activeCheck=worker
            worker.start()
        }.show()
}

internal fun MainActivity.diagnosticsPage() {
    subpage(tr(R.string.prefs_diagnostics))
    quietAction(tr(R.string.prefs_check_again),headerActions,"refresh") {
        if(activeCheck==null) {
            show(CHECK_PAGE)
            android.widget.Toast.makeText(this,tr(R.string.prefs_status_refreshed),android.widget.Toast.LENGTH_SHORT).show()
        } else toast(tr(R.string.prefs_test_in_progress))
    }.apply {
        layoutParams=LinearLayout.LayoutParams(-2,-2)
        textSize=13f; minWidth=0; compoundDrawablePadding=dp(6); setPadding(dp(8),0,dp(4),0)
    }
    val issue=firstIssue()
    if(issue!=null) {
        val next=group()
        val line=row(next)
        label(tr(issue.reason),15f,true,line).apply {
            setTextColor(palette.error); layoutParams=LinearLayout.LayoutParams(0,-2,1f)
        }
        quietAction(tr(issue.action),line,"arrow") { issue.open() }.apply {
            textSize=14f; minWidth=0; setPadding(dp(6),0,0,0)
            compoundDrawablePadding=dp(5); maxWidth=dp(161); layoutParams=LinearLayout.LayoutParams(-2,-2)
        }
        if(issue.detail.isNotEmpty()) label(issue.detail,13f,parent=next).setPadding(0,0,0,dp(12))
    }
    val runtime=group(R.string.prefs_local_check)
    val access=notificationAccess()
    fun accessPage()=openSystem(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    entry(runtime,R.string.status_access,tr(if(access) R.string.access_granted else R.string.access_missing),tone=availabilityColor(access)) { accessPage() }
    val connected=InboxListener.connected
    entry(runtime,R.string.status_connection,tr(if(connected) R.string.connection_active else R.string.connection_missing),tone=availabilityColor(connected)) { accessPage() }
    val exact=TimerEngine.exact(this)
    entry(runtime,R.string.status_alarm,tr(if(exact) R.string.alarm_available else R.string.prefs_test_alarm),tone=availabilityColor(exact),
        action=if(Build.VERSION.SDK_INT>=31) ({ openSystem(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName"))) }) else null)
    val state=BackgroundGuide.read(this)
    entry(runtime,R.string.prefs_test_battery,tr(if(state.batteryExempt) R.string.prefs_test_ignore else R.string.prefs_optimized),
        tone=availabilityColor(if(state.batteryExempt) true else null)) { show(4) }
    entry(runtime,R.string.status_background,tr(when(state.backgroundRestricted) {
        true -> R.string.prefs_restricted
        false -> R.string.background_not_reported
        null -> R.string.prefs_unknown_status
    }),tone=availabilityColor(state.backgroundRestricted?.not())) { show(4) }
    entry(runtime,R.string.prefs_test_auto,tr(R.string.prefs_test_manual)) { show(4) }
    if(state.powerSaveMode) entry(runtime,R.string.power_saver_active,tone=palette.error) {
        openSystem(Intent(AndroidSettings.ACTION_BATTERY_SAVER_SETTINGS))
    }
    if(settings.destination==DeliveryTarget.LOCAL) {
        val available=LocalNotifier.status(this)==LocalNoticeStatus.READY
        entry(runtime,R.string.prefs_alerts,tr(if(available) R.string.enabled else R.string.prefs_test_alarm),tone=availabilityColor(available)) { show(5) }
    }
    val remote=group(R.string.prefs_services)
    fun service(title: String,target: Int,configured: Boolean,stamp: TestStamp?) {
        val line=settingLine(remote)
        line.orientation=LinearLayout.VERTICAL
        line.gravity=android.view.Gravity.START; line.setPadding(0,dp(6),0,dp(6))
        label(title,15f,true,line).apply {
            setCompoundDrawablesRelative(null,null,UiSymbols.drawable(context,"chevron",palette.secondary,16),null)
            layoutParams=LinearLayout.LayoutParams(-1,-2); setPadding(0,dp(4),0,0)
        }
        label(if(configured) testCaption(stamp,target==AI_PAGE) else tr(R.string.prefs_missing),13f,parent=line)
            .setTextColor(availabilityColor(if(configured) stamp?.passed else null))
        ripple(line); line.setOnClickListener { show(target) }
    }
    service(tr(R.string.prefs_provider_detail,settings.provider.title,settings.model),AI_PAGE,settings.hasKey,settings.lastTest(settings.provider.id))
    val target=settings.destination
    service(targetName(target),DELIVERY_PAGE,target==DeliveryTarget.LOCAL || settings.hasWebhook,settings.lastTest(target.name))
    pendingHistory(remote)
    testLabel(content)
    saveBar(if(settings.enabled) R.string.prefs_test_all else R.string.prefs_enable) {
        if(!settings.enabled) {
            draft.enableOnSave=true; show(AI_PAGE); return@saveBar
        }
        val config=readCredential { settings.snapshot() }
        when {
            config==null -> toast(tr(R.string.key_unreadable))
            config.ai.key.isBlank() -> toast(tr(R.string.configure_ai_required))
            !Network.validUrl(config.ai.endpoint) -> toast(tr(R.string.endpoint_invalid))
            target==DeliveryTarget.FEISHU && !Network.validUrl(config.webhook,true) -> toast(tr(R.string.configure_required))
            target==DeliveryTarget.LOCAL && LocalNotifier.status(this)!=LocalNoticeStatus.READY -> show(5)
            else -> confirmTest(TestMode.BOTH,config,findViewById(R.id.check_action)) { result ->
                result.analysis?.let { settings.recordTest(config.ai.provider.id,it) }
                result.delivery?.let { settings.recordTest(target.name,it) }
                val success=result.delivery?.passed==true
                show(CHECK_PAGE)
                val feedback=findViewById<TextView>(R.id.test_output)
                feedback.visibility=View.VISIBLE
                feedback.text=when {
                    result.analysis?.passed==false -> tr(R.string.prefs_ai)+" · "+LocaleHelper.renderError(this,result.analysis.error)+" · "+tr(R.string.prefs_test_skip)
                    result.delivery!=null && !success -> targetName(target)+" · "+LocaleHelper.renderError(this,result.delivery.error)
                    else -> tr(R.string.prefs_test_success)
                }
                feedback.setTextColor(availabilityColor(success))
                toast(feedback.text.toString())
            }
        }
    }.id=R.id.check_action
}
