package com.focusinbox.app

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.view.Gravity
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import java.net.URL

internal fun Context.notificationAccess(): Boolean {
    val component=ComponentName(this,InboxListener::class.java)
    return if(Build.VERSION.SDK_INT>=27) getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component)
    else AndroidSettings.Secure.getString(contentResolver,"enabled_notification_listeners").orEmpty()
        .split(":").any { ComponentName.unflattenFromString(it)==component }
}

internal fun MainActivity.setupStep(): Int {
    if(!notificationAccess() || !InboxListener.connected) return 1
    if(!settings.enabled || !settings.hasKey) return 2
    if(settings.lastTest(settings.destination.name)?.passed!=true) return 3
    settings.showSetup=false
    return 0
}

internal fun MainActivity.setupBanner(parent: LinearLayout, step: Int) {
    val bar=group(parent=parent)
    val line=row(bar)
    val title=tr(when(step) {
        1 -> R.string.setup_access
        2 -> R.string.setup_ai
        else -> R.string.setup_test
    })
    quietAction(tr(R.string.setup_step,step,title),line,"arrow") {
        when(step) {
            1 -> openSystem(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            2 -> { draft.enableOnSave=true; show(AI_PAGE) }
            else -> show(DELIVERY_PAGE)
        }
    }.apply {
        id=R.id.setup_action; textSize=14f; setPadding(0,0,dp(6),0)
        layoutParams=LinearLayout.LayoutParams(0,-2,1f)
    }
    line.addView(ImageButton(this).apply {
        id=R.id.setup_skip; contentDescription=tr(R.string.setup_skip)
        setImageDrawable(UiSymbols.drawable(context,"close",palette.secondary,17))
        ripple(this); setOnClickListener { settings.showSetup=false; show(0) }
    },LinearLayout.LayoutParams(dp(48),dp(48)))
}

internal class SetupIssue(val reason: Int, val action: Int, val detail: String = "", val open: () -> Unit)

/** Resolve the first blocker in collection → scheduling → analysis → delivery order. */
internal fun MainActivity.firstIssue(): SetupIssue? {
    val local=settings.destination==DeliveryTarget.LOCAL
    return when {
        !notificationAccess() -> SetupIssue(R.string.prefs_problem_access,R.string.prefs_fix_access) {
            openSystem(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        !InboxListener.connected -> SetupIssue(R.string.prefs_unavailable,R.string.prefs_fix_connection) {
            openSystem(Intent(AndroidSettings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        !TimerEngine.exact(this) && Build.VERSION.SDK_INT>=31 -> SetupIssue(R.string.prefs_problem_alarm,R.string.prefs_fix_alarm) {
            openSystem(Intent(AndroidSettings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,Uri.parse("package:$packageName")))
        }
        BackgroundGuide.read(this).backgroundRestricted==true -> SetupIssue(R.string.prefs_restricted,R.string.prefs_fix_background) { show(4) }
        settings.enabled && !settings.hasKey -> SetupIssue(R.string.prefs_unconfigured_ai,R.string.prefs_fix_ai) { show(AI_PAGE) }
        settings.enabled && local && LocalNotifier.status(this)!=LocalNoticeStatus.READY ->
            SetupIssue(R.string.design_local_permission,R.string.prefs_fix_local) { show(5) }
        !local && (settings.enabled || settings.codesActive) && !settings.hasWebhook ->
            SetupIssue(R.string.prefs_needs_webhook,R.string.prefs_fix_deliver) { show(DELIVERY_PAGE) }
        settings.enabled || settings.codesActive -> serviceIssue()
        else -> null
    }
}

private fun MainActivity.serviceIssue(): SetupIssue? {
    val ai=settings.lastTest(settings.provider.id)
    val delivery=settings.lastTest(settings.destination.name)
    if(settings.enabled && ai?.passed==false)
        return SetupIssue(R.string.prefs_test_stage_ai,R.string.prefs_fix_service,testCaption(ai,true)) { show(AI_PAGE) }
    if(delivery?.passed==false) {
        val reason=if(delivery.error==ErrorCode.SEND_UNCERTAIN.encoded()) R.string.prefs_last_uncertain else R.string.prefs_test_stage_delivery
        return SetupIssue(reason,R.string.prefs_fix_test,testCaption(delivery,false)) { show(DELIVERY_PAGE) }
    }
    return null
}

// A successful test and older undelivered summaries can coexist. Keep them independently actionable.
internal fun MainActivity.pendingHistory(parent:LinearLayout) {
    val report=Store(this).use { it.focusReport() }
    val caption=when {
        report.count==1 && report.status=="WAITING_RETRY" -> tr(R.string.prefs_waiting_retry)
        report.count>0 -> tr(R.string.focus_attention,report.count)
        report.gapAt!=null -> tr(R.string.focus_gap)
        else -> return
    }
    entry(parent,R.string.prefs_view_history,caption,rowId=R.id.pending_history,tone=palette.waiting) {
        openSummaries()
    }
}

private fun MainActivity.overviewStatus() {
    val issue=firstIssue()
    val ready=settings.enabled && settings.hasKey && settings.lastTest(settings.provider.id)?.passed==true &&
        settings.lastTest(settings.destination.name)?.passed==true
    val color=availabilityColor(if(issue!=null) false else if(ready) true else null)
    val section=group()
    val bar=row(section).apply {
        id=R.id.settings_diagnostics; minimumHeight=dp(74); ripple(this)
        setOnClickListener { show(CHECK_PAGE) }
    }
    val text=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(0,dp(11),0,dp(11)) }
    bar.addView(text,LinearLayout.LayoutParams(0,-2,1f))
    val title=when {
        issue!=null -> issue.reason
        !settings.enabled -> R.string.prefs_check_paused
        ready -> R.string.prefs_healthy
        else -> R.string.prefs_unverified
    }
    label(tr(title),17f,true,text).apply {
        id=R.id.check_overview
        setCompoundDrawablesRelative(GradientDrawable().apply { shape=GradientDrawable.OVAL; setColor(color); setBounds(0,0,dp(9),dp(9)) },null,null,null)
        compoundDrawablePadding=dp(8); setPadding(0,0,0,dp(2))
    }
    val subtitle=when(issue?.reason) {
        R.string.prefs_problem_access, R.string.prefs_unavailable -> R.string.prefs_access_help
        R.string.prefs_problem_alarm -> R.string.prefs_alarm_help
        R.string.prefs_test_stage_ai, R.string.prefs_test_stage_delivery -> R.string.prefs_test_help
        R.string.prefs_last_uncertain -> R.string.prefs_test_help
        else -> R.string.prefs_listening
    }
    val description=if(ready && issue==null) settings.provider.title+" · "+targetName(settings.destination) else tr(subtitle)
    label(description,13f,parent=text).setPadding(0,0,dp(5),0)
    label(tr(R.string.prefs_check),14f,parent=bar).apply {
        setTextColor(accent); gravity=Gravity.END or Gravity.CENTER_VERTICAL
        setCompoundDrawablesRelative(null,null,UiSymbols.drawable(context,"chevron",accent,16),null)
        maxWidth=dp(108)
    }
    pendingHistory(section)
}

internal fun MainActivity.consent(ai: AiConfig, switching: Boolean=false, yes: () -> Unit) {
    alert().setTitle(tr(if(switching) R.string.prefs_switch_ai else R.string.cloud_consent_title))
        .setMessage(tr(R.string.prefs_consent,ai.provider.title,URL(ai.endpoint).host))
        .setNegativeButton(tr(R.string.cancel),null)
        .setPositiveButton(tr(if(switching) R.string.confirm else R.string.cloud_consent_yes)) { _,_ -> yes() }.show()
}

internal fun MainActivity.preferences() {
    overviewStatus()
    val processing=group(R.string.prefs_message)
    switchRow(processing,R.string.prefs_switch,settings.enabled,R.id.analysis_switch,"spark") { toggle,on ->
        if(!on) {
            settings.enabled=false; FocusWidgets.refresh(this); show(2)
        } else {
            toggle.isChecked=false
            val ai=readCredential { settings.config(settings.provider) }
            if(ai==null || ai.key.isBlank() || !Network.validUrl(ai.endpoint) || ai.model.isBlank()) {
                draft.enableOnSave=true
                show(AI_PAGE)
            } else if(settings.destination==DeliveryTarget.FEISHU && readCredential { Network.validUrl(settings.webhook,true) }!=true) {
                toast(tr(R.string.configure_required)); show(DELIVERY_PAGE)
            } else consent(ai) { settings.enabled=true; FocusWidgets.refresh(this); show(2) }
        }
    }
    entry(processing,R.string.prefs_ai,settings.provider.title,"settings",R.id.settings_ai) { show(AI_PAGE) }
    entry(processing,R.string.delivery_label,targetName(settings.destination),"notifications",R.id.settings_delivery) { show(DELIVERY_PAGE) }
    val rules=Store(this).use { db ->
        db.filters().size+db.messageRules().count { it.expiresAt==0L || it.expiresAt>System.currentTimeMillis() }
    }
    val filterValue=when {
        rules>0 -> resources.getQuantityString(R.plurals.prefs_rules,rules,rules)
        settings.prompt.isNotBlank() || settings.groupLevel!=FilterLevel.NORMAL || settings.mailLevel!=FilterLevel.NORMAL -> tr(R.string.prefs_custom)
        else -> tr(R.string.prefs_no_rules)
    }
    entry(processing,R.string.prefs_filters,filterValue,"filter",R.id.settings_filters) { show(3) }
    val urgent=when {
        !settings.urgentAlerts -> R.string.disabled
        !settings.enabled -> R.string.urgent_paused
        else -> R.string.enabled
    }
    entry(processing,R.string.urgent_title,tr(urgent),"bolt",R.id.urgent_settings,
        if(urgent==R.string.enabled) palette.success else palette.secondary) { show(URGENT_PAGE) }
    if(settings.destination==DeliveryTarget.FEISHU) {
        switchRow(processing,R.string.codes_enable,settings.forwardCodes,R.id.code_switch,"send") { toggle,on ->
            if(!on) { settings.forwardCodes=false; show(2) }
            else {
                toggle.isChecked=false
                if(readCredential { Network.validUrl(settings.webhook,true) }!=true) {
                    toast(tr(R.string.configure_required)); show(DELIVERY_PAGE)
                } else alert().setTitle(tr(R.string.prefs_codes_title)).setMessage(tr(R.string.prefs_codes_note))
                    .setNegativeButton(tr(R.string.cancel),null)
                    .setPositiveButton(tr(R.string.prefs_codes_on)) { _,_ -> settings.forwardCodes=true; show(2) }.show()
            }
        }
    }

    val focus=group(R.string.prefs_focus)
    switchRow(focus,R.string.task_follow,Store(this).use { it.followTasks() },R.id.task_follow,"calendar") { _,on ->
        Store(this).use { it.followTasks(on) }
        toast(tr(if(on) R.string.task_follow_on else R.string.task_follow_off))
    }
    switchRow(focus,R.string.ag_auto,Store(this).use { it.autoAgenda() },R.id.ag_auto,"calendar") { _,on ->
        Store(this).use { it.autoAgenda(on) }
        TimerEngine.agendaChanged(this)
        toast(tr(if(on) R.string.ag_on else R.string.ag_off))
    }
    entry(focus,R.string.sync_title,icon="calendar") { show(SYNC_PAGE) }
    entry(focus,R.string.task_backup,icon="lock") { plannerFiles() }
    entry(focus,R.string.preset_title,icon="focus",rowId=R.id.settings_presets) { show(PRESETS_PAGE) }
    entry(focus,R.string.review_title,icon="pulse",rowId=R.id.review_settings) { openReview() }
    entry(focus,R.string.preset_widgets,tr(WidgetLook.read(this).style.label),"widgets",R.id.widget_settings) { show(WIDGET_PAGE) }
    entry(focus,R.string.prefs_background,icon="shield",rowId=R.id.settings_background) { show(4) }
    if(settings.destination==DeliveryTarget.LOCAL)
        entry(focus,R.string.prefs_dnd,icon="dnd",rowId=R.id.settings_dnd) { show(5) }
    entry(focus,R.string.prefs_dim,tr(if(settings.dimBlack) R.string.prefs_dim_black else R.string.prefs_dim_clock),"moon",R.id.settings_dim) { show(DIM_PAGE) }

    val general=group(R.string.design_general_group)
    picker(general,R.string.appearance_title,listOf(R.string.appearance_system,R.string.appearance_light,R.string.appearance_dark).map { tr(it) },
        settings.appearance.ordinal,R.id.appearance_picker,"contrast") {
        settings.appearance=AppearanceMode.entries[it]
        refreshLanguage(settings.language,force=true)
        FocusWidgets.refresh(this)
    }
    picker(general,R.string.language_title,listOf(tr(R.string.language_chinese),tr(R.string.language_english)),
        settings.language.ordinal,R.id.language_picker,"globe") {
        LocaleHelper.change(this,UiLanguage.entries[it])
        refreshLanguage(UiLanguage.entries[it])
    }
    entry(general,R.string.prefs_data,icon="lock",rowId=R.id.settings_data) { show(DATA_PAGE) }
    entry(general,R.string.prefs_about,version(),"info",R.id.settings_about) { show(ABOUT_PAGE) }
}

internal fun MainActivity.dimPage() {
    subpage(tr(R.string.prefs_dim))
    val section=group()
    switchRow(section,R.string.prefs_dim_hidden,settings.dimBlack,R.id.dim_black,"moon") { _,on -> settings.dimBlack=on }
    switchRow(section,R.string.prefs_dim_notes,settings.dimNotes,R.id.dim_notes,"edit") { _,on -> settings.dimNotes=on }
    label(tr(R.string.prefs_dim_subtitle),13f)
}

@Suppress("DEPRECATION")
private fun MainActivity.version()=packageManager.getPackageInfo(packageName,0).versionName.orEmpty()

private fun MainActivity.openProject(path: String) {
    val url="https://github.com/HITzengyz/StillBrief"+path
    try { startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(url))) }
    catch(_: ActivityNotFoundException) { toast(tr(R.string.prefs_open_link)) }
}
private val MainActivity.english get()=settings.language==UiLanguage.ENGLISH
private fun MainActivity.privacy()=openProject("/blob/main/"+if(english) "PRIVACY.en.md" else "PRIVACY.md")

internal fun MainActivity.aboutPage() {
    subpage(tr(R.string.prefs_about))
    label(tr(R.string.app_name),24f,true).apply {
        gravity=Gravity.CENTER; setPadding(0,dp(30),0,dp(4))
        setCompoundDrawablesRelative(null,UiSymbols.drawable(context,"mark",accent,58),null,null)
        compoundDrawablePadding=dp(12); layoutParams=LinearLayout.LayoutParams(-1,-2)
    }
    label(tr(R.string.prefs_version,version()),14f).apply { gravity=Gravity.CENTER; setPadding(0,0,0,dp(20)); setTextColor(palette.secondary) }
    val links=group()
    entry(links,R.string.prefs_updates) { openProject("/releases/latest") }
    entry(links,R.string.prefs_doc) { openProject(if(english) "/blob/main/README.en.md" else "#上手指南") }
    entry(links,R.string.prefs_issues) { openProject("/issues") }
    entry(links,R.string.prefs_github) { openProject("") }
    val info=group()
    entry(info,R.string.prefs_privacy) { privacy() }
    entry(info,R.string.prefs_license,"MIT") { openProject("/blob/main/LICENSE") }
    entry(info,R.string.prefs_notices) { openProject("/blob/main/THIRD_PARTY_NOTICES") }
}

internal fun MainActivity.dataPage() {
    subpage(tr(R.string.prefs_data))
    val links=group()
    entry(links,R.string.prefs_privacy,icon="lock") { privacy() }
    label(tr(R.string.retention_help),13f)
    val actions=group()
    fun destructive(title: Int,confirm: Int,explain: Int,action: () -> Unit) {
        val line=entry(actions,title) {
            alert().setTitle(tr(confirm)).setMessage(tr(explain))
                .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.delete)) { _,_ -> action() }.show()
        }
        (line.getChildAt(0) as TextView).setTextColor(palette.error)
    }
    destructive(R.string.delete_records,R.string.delete_records_title,R.string.delete_records_help) {
        val deleted=Store(this).use { it.clear() }
        if(deleted) { FocusWidgets.refresh(this); getSharedPreferences("testEchoes",android.content.Context.MODE_PRIVATE).edit().clear().apply() }
        toast(tr(if(deleted) R.string.records_deleted else R.string.records_busy))
    }
    destructive(R.string.delete_keys,R.string.delete_keys_title,R.string.delete_keys_help) {
        DesktopBrief.enable(this,false)
        settings.clearSecrets(); remotePrefs().edit().clear().apply()
        DesktopLink.refresh(this,reset=true)
        PlanSync.schedule(this)
        draft.ai=null; draft.delivery=null
        FocusWidgets.refresh(this); closePage()
    }
}
