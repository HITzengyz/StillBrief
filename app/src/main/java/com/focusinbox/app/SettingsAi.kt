package com.focusinbox.app

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.graphics.drawable.RotateDrawable
import android.view.View
import android.widget.*

internal fun MainActivity.aiPage() {
    subpage(tr(R.string.prefs_ai))
    val old=draft.ai
    val edits=old?.values?.toMutableMap() ?: mutableMapOf()
    val unreadable=old?.unreadable?.toMutableSet() ?: mutableSetOf()
    var selected=old?.provider ?: settings.provider
    val tested=mutableMapOf<Provider,TestStamp?>()
    old?.let { tested[selected]=it.test }
    fun load(p: Provider): AiConfig = edits.getOrPut(p) {
        readCredential { settings.config(p) } ?: run {
            unreadable.add(p)
            AiConfig(p,"",settings.providerEndpoint(p),settings.providerModel(p),"")
        }
    }
    fun currentStamp(p: Provider)=if(tested.containsKey(p)) tested[p] else if(old?.values?.contains(p)==true || p in unreadable) null else settings.lastTest(p.id)
    val initial=load(selected)
    val panel=card()
    label(tr(R.string.provider_label),14f,true,panel)
    val providers=Provider.entries
    val picker=MintSpinner(this,providers.map { it.title },selected.ordinal,tr(R.string.provider_label),icon={ position ->
        val provider=providers[position]
        val res=when(provider) {
            Provider.DEEPSEEK -> R.drawable.ic_deepseek
            Provider.OPENAI -> R.drawable.ic_openai
            Provider.ANTHROPIC -> R.drawable.ic_anthropic
        }
        getDrawable(res)!!.mutate().apply {
            setTint(if(provider==Provider.DEEPSEEK) accent else ink)
            setBounds(0,0,dp(23),dp(23))
        }
    }).apply { id=R.id.provider_select }
    panel.addView(picker,LinearLayout.LayoutParams(-1,-2))
    val keyLabel=label(tr(R.string.api_key_label,selected.title),14f,true,panel).apply { setPadding(0,dp(19),0,dp(8)) }
    val keyField=ApiKeyField(this,initial.key)
    apiKeyField=keyField
    panel.addView(keyField,LinearLayout.LayoutParams(-1,-2))
    val api=keyField.editText
    val keyStatus=label("",13f,parent=panel).apply { id=R.id.key_status }
    val advanced=LinearLayout(this).apply {
        id=R.id.advanced_fields; orientation=LinearLayout.VERTICAL
        visibility=if(old?.expanded==true) View.VISIBLE else View.GONE
    }
    val model=field(tr(R.string.model_label),initial.model,parent=advanced)
    val endpoint=field(tr(R.string.endpoint_label),initial.endpoint,parent=advanced)
    divider(panel,4)
    val toggle=quietAction(tr(R.string.prefs_advanced),panel,"down") {}.apply {
        id=R.id.advanced_toggle; setPadding(0,0,0,0); textSize=14f
    }
    panel.addView(advanced)
    val arrow=RotateDrawable().apply {
        drawable=toggle.compoundDrawables[2]; toDegrees=180f
        level=if(advanced.visibility==View.VISIBLE) 10000 else 0
    }
    toggle.setCompoundDrawablesWithIntrinsicBounds(null,null,arrow,null)
    val turn=ObjectAnimator.ofInt(arrow,"level",0,10000).apply { duration=220; interpolator=UiMotion.glide }
    fun describe() {
        toggle.contentDescription=tr(if(advanced.visibility==View.VISIBLE) R.string.advanced_collapse else R.string.advanced_expand)
    }
    describe()
    toggle.setOnClickListener {
        UiMotion.changeLayout(content) {
            advanced.visibility=if(advanced.visibility==View.GONE) View.VISIBLE else View.GONE
            describe()
        }
        turn.cancel()
        val end=if(advanced.visibility==View.VISIBLE) 10000 else 0
        if(ValueAnimator.areAnimatorsEnabled()) { turn.setIntValues(arrow.level,end); turn.start() }
        else arrow.level=end
    }
    fun value()=AiConfig(selected,api.text.toString().trim(),endpoint.text.toString().trim(),model.text.toString().trim(),"",settings.language)
    val output=testLabel(content)
    fun refresh() {
        val warning=selected in unreadable && api.text.isBlank()
        keyStatus.text=when {
            warning -> tr(R.string.key_unreadable)
            api.text.isBlank() && settings.hasKey && selected==settings.provider -> tr(R.string.prefs_key_change)
            else -> tr(R.string.prefs_current_model,model.text.toString())
        }
        keyStatus.setTextColor(if(warning) palette.error else palette.secondary)
        showTest(output,currentStamp(selected),true)
    }
    refresh()
    var edited=old!=null
    var switching=false
    listOf(api,endpoint,model).forEach { input ->
        input.onEdit {
            if(!switching) { edited=true; tested[selected]=null; refresh() }
        }
    }
    watchPicker(picker,selected.ordinal) { position ->
        edits[selected]=value()
        selected=providers[position]
        val next=load(selected)
        switching=true
        keyField.conceal()
        keyLabel.text=tr(R.string.api_key_label,selected.title)
        api.setText(next.key); endpoint.setText(next.endpoint); model.setText(next.model)
        switching=false
        refresh()
    }
    fun validate(ai: AiConfig,requireKey: Boolean): Boolean {
        val error=when {
            requireKey && ai.key.isBlank() -> R.string.prefs_no_key
            ai.model.isBlank() -> R.string.error_model_required
            !Network.validUrl(ai.endpoint) -> R.string.endpoint_invalid
            else -> return true
        }
        if(error!=R.string.prefs_no_key && advanced.visibility==View.GONE) toggle.performClick()
        toast(tr(error))
        return false
    }
    lateinit var test: Button
    test=button(tr(R.string.prefs_test_provider)) {
        val ai=value()
        if(!validate(ai,true)) return@button
        val config=RunConfig(false,ai,"","",DeliveryTarget.LOCAL)
        confirmTest(TestMode.ANALYSIS,config,test) { result ->
            val stamp=result.analysis ?: return@confirmTest
            if(settings.provider==ai.provider && settings.endpoint==ai.endpoint && settings.model==ai.model && readCredential { settings.apiKey }==ai.key)
                settings.recordTest(ai.provider.id,stamp)
            val now=value()
            if(now.provider==ai.provider && now.model==ai.model && now.key==ai.key && now.endpoint==ai.endpoint) {
                tested[selected]=stamp; refresh()
            }
        }
    }.apply { id=R.id.analyze_test }
    label(tr(R.string.prefs_credential_help),13f)
    captureForm={
        edits[selected]=value()
        draft.ai=if(edited || selected!=settings.provider || advanced.visibility==View.VISIBLE)
            AiEditor(selected,edits.toMap(),advanced.visibility==View.VISIBLE,currentStamp(selected),unreadable.toSet())
            else null
    }
    saveBar(if(draft.enableOnSave && !settings.enabled) R.string.prefs_save_on else R.string.prefs_save) {
        val ai=value()
        val turningOn=draft.enableOnSave && !settings.enabled
        val clearing=ai.key.isBlank() && selected==settings.provider && settings.hasKey
        if(!validate(ai,!clearing || turningOn)) return@saveBar
        if(turningOn && settings.destination==DeliveryTarget.FEISHU && readCredential { Network.validUrl(settings.webhook,true) }!=true) {
            toast(tr(R.string.configure_required)); return@saveBar
        }
        fun save() {
            if(readCredential { settings.saveProvider(ai,settings.enabled || turningOn,currentStamp(selected)) }!=true) {
                toast(tr(R.string.prefs_saved_error)); return
            }
            captureForm=null; draft.ai=null; draft.enableOnSave=false
            FocusWidgets.refresh(this); toast(tr(R.string.prefs_saved)); closePage()
        }
        when {
            clearing -> alert().setTitle(tr(R.string.prefs_clear_key)).setNegativeButton(tr(R.string.cancel),null)
                .setPositiveButton(tr(R.string.delete)) { _,_ -> save() }.show()
            turningOn || settings.enabled && (settings.provider!=selected || settings.endpoint!=ai.endpoint) ->
                consent(ai,settings.enabled) { save() }
            else -> save()
        }
    }
}
