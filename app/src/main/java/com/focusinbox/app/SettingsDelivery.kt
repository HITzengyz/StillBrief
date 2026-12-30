package com.focusinbox.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.View
import android.widget.*

internal fun EditText.onEdit(change: () -> Unit) {
    addTextChangedListener(object: android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?,start: Int,count: Int,after: Int)=Unit
        override fun onTextChanged(s: CharSequence?,start: Int,before: Int,count: Int)=Unit
        override fun afterTextChanged(s: android.text.Editable?)=change()
    })
}

internal fun MainActivity.deliveryPage() {
    subpage(tr(R.string.delivery_label))
    val original=draft.delivery
    var selected=original?.target ?: settings.destination
    var edited=original!=null
    var loaded=original?.loaded ?: false
    var unreadable=original?.unreadable ?: false
    var stamp=if(original!=null) original.test else settings.lastTest(DeliveryTarget.FEISHU.name)
    val options=group()
    val choices=DeliveryTarget.entries.associateWith { target ->
        val local=target==DeliveryTarget.LOCAL
        val line=settingLine(options,if(local) "phone" else "send")
        line.id=if(local) R.id.delivery_local_option else R.id.delivery_feishu_option
        ripple(line)
        val text=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(0,dp(11),0,dp(11)) }
        line.addView(text,LinearLayout.LayoutParams(0,-2,1f))
        val title=label(targetName(target),16f,true,text).apply { setPadding(0,0,0,0) }
        label(tr(if(local) R.string.prefs_local_subtitle else R.string.prefs_remote_subtitle),13f,parent=text).setPadding(0,dp(2),0,0)
        val check=ImageView(this).apply {
            setImageDrawable(UiSymbols.drawable(context,"check",palette.onAccent,16))
            background=GradientDrawable().apply { shape=GradientDrawable.OVAL; setColor(accent) }
            setPadding(dp(4),dp(4),dp(4),dp(4)); importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        line.addView(check,LinearLayout.LayoutParams(dp(23),dp(23)))
        Triple(line,title,check)
    }
    val local=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
    content.addView(local)
    localControls(local)
    val remote=card()
    val hook=field(tr(R.string.prefs_remote_hook),original?.hook.orEmpty(),secret=true,parent=remote)
    val sign=field(tr(R.string.prefs_remote_sign),original?.signing.orEmpty(),secret=true,parent=remote)
    label(tr(R.string.prefs_remote_help),13f,parent=remote)
    val warning=label("",13f,parent=remote).apply { setTextColor(palette.error) }
    val output=testLabel(remote)
    fun refresh() {
        pageActions.visibility=if(selected==DeliveryTarget.LOCAL && settings.destination==selected) View.GONE else View.VISIBLE
        choices.forEach { (target,views) ->
            val (line,title,check)=views
            line.isSelected=target==selected
            title.setTextColor(if(line.isSelected) accent else ink)
            check.visibility=if(line.isSelected) View.VISIBLE else View.INVISIBLE
        }
        val feishu=selected==DeliveryTarget.FEISHU
        local.visibility=if(feishu) View.GONE else View.VISIBLE
        remote.visibility=if(feishu) View.VISIBLE else View.GONE
        if(feishu && !loaded) {
            val pair=readCredential { settings.webhook to settings.signingKey }
            if(pair==null) { unreadable=true; stamp=null }
            else { hook.setText(pair.first); sign.setText(pair.second) }
            loaded=true
        }
        warning.visibility=if(unreadable) View.VISIBLE else View.GONE
        warning.text=tr(R.string.key_unreadable)
        showTest(output,stamp,false)
    }
    choices.forEach { (target,views) ->
        views.first.setOnClickListener {
            if(target!=selected) UiMotion.changeLayout(content) { selected=target; refresh() }
        }
    }
    listOf(hook,sign).forEach { it.onEdit {
        if(loaded) { edited=true; stamp=null; showTest(output,null,false) }
    } }
    fun webhook()=hook.text.toString().trim()
    fun signing()=sign.text.toString().trim()
    lateinit var test: Button
    test=button(tr(R.string.prefs_test_channel),remote) {
        val address=webhook()
        if(!Network.validUrl(address,true)) { toast(tr(R.string.configure_required)); return@button }
        val p=settings.provider
        val config=RunConfig(false,AiConfig(p,"",p.endpoint,p.model,"",settings.language),address,signing(),DeliveryTarget.FEISHU)
        confirmTest(TestMode.REMINDER,config,test) { result ->
            val sent=result.delivery ?: return@confirmTest
            if(readCredential { settings.webhook==address && settings.signingKey==config.signingKey }==true)
                settings.recordTest(DeliveryTarget.FEISHU.name,sent)
            if(webhook()==address && signing()==config.signingKey) { stamp=sent; showTest(output,stamp,false) }
        }
    }.apply { id=R.id.remote_test }
    captureForm={
        draft.delivery=if(edited || selected!=settings.destination) DeliveryEditor(selected,webhook(),signing(),loaded,stamp,unreadable)
            else null
    }
    saveBar {
        val feishu=selected==DeliveryTarget.FEISHU
        if(feishu && !Network.validUrl(webhook(),true)) { toast(tr(R.string.configure_required)); return@saveBar }
        fun save() {
            if(readCredential { settings.saveDelivery(selected,webhook(),signing(),stamp) }!=true) {
                toast(tr(R.string.prefs_saved_error)); return
            }
            captureForm=null; draft.delivery=null
            FocusWidgets.refresh(this); toast(tr(R.string.prefs_saved)); closePage()
        }
        if(feishu && settings.forwardCodes && (settings.destination!=selected || readCredential { settings.webhook }!=webhook())) {
            alert().setTitle(tr(R.string.prefs_codes_title)).setMessage(tr(R.string.prefs_codes_resume)+"\n\n"+tr(R.string.prefs_codes_note))
                .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.prefs_save)) { _,_ -> save() }.show()
        } else save()
    }
    refresh()
}

internal fun MainActivity.localControls(parent: LinearLayout,standalone: Boolean=false) {
    val access=card(parent)
    localStatusView=label("",14f,true,access)
    refreshLocalStatus()
    val status=LocalNotifier.status(this)
    if(status!=LocalNoticeStatus.READY) {
        button(tr(R.string.prefs_fix_local),access,primary=true) {
            when {
                Build.VERSION.SDK_INT>=33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED ->
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS),701)
                status==LocalNoticeStatus.CHANNEL_BLOCKED -> openSystem(LocalNotifier.channelSettings(this))
                else -> openSystem(LocalNotifier.appSettings(this))
            }
        }
    } else button(tr(R.string.local_test_button),access) {
        val stamp=try {
            LocalNotifier.sendTest(this)
            TestStamp()
        } catch(e: AppFailure) { TestStamp(error=e.code.encoded(e.number)) }
        settings.recordTest(DeliveryTarget.LOCAL.name,stamp)
        toast(if(stamp.passed) tr(R.string.local_test_sent) else LocaleHelper.renderError(this,stamp.error))
        refreshLocalStatus()
    }
    val help=LinearLayout(this).apply {
        orientation=LinearLayout.VERTICAL; visibility=if(standalone) View.VISIBLE else View.GONE
    }
    if(!standalone) quietAction(tr(R.string.prefs_more_notifications),access,"down") {
        UiMotion.changeLayout(content) { help.visibility=if(help.visibility==View.VISIBLE) View.GONE else View.VISIBLE }
    }
    parent.addView(help)
    val system=group(parent=help)
    entry(system,R.string.local_app_settings) { openSystem(LocalNotifier.appSettings(this)) }
    entry(system,R.string.local_channel_settings) { openSystem(LocalNotifier.channelSettings(this)) }
    val dnd=card(help)
    label(tr(R.string.local_dnd_title),17f,true,dnd)
    label(tr(R.string.local_dnd_help,tr(R.string.app_name)),14f,parent=dnd)
    quietAction(tr(R.string.local_dnd_settings),dnd) {
        if(!LocalNotifier.openDndSettings { startActivity(it) }) toast(tr(R.string.local_dnd_missing))
    }
}
