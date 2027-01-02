package com.focusinbox.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import android.net.Uri
import android.widget.LinearLayout
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.Instant
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread

internal const val SYNC_PAGE=17
internal const val CALENDAR_PERMISSION=814
internal const val PAIR_PLAN=815
internal const val EXPORT_CALENDAR=816

internal fun MainActivity.syncPage() {
    syncRevision=PlanSync.revision.get()
    subpage(tr(R.string.sync_title))
    val prefs=planPrefs()
    val cal=prefs.target()
    fun note(group:LinearLayout,text:String,color:Int=palette.secondary) {
        label(text,14f,parent=group).apply { setTextColor(color); setPadding(dp(4),dp(9),dp(4),dp(9)) }
    }
    fun status(group:LinearLayout,key:String) {
        val error=when(prefs.getString(key+"Error",null)) {
            "old" -> R.string.relay_old_server
            "auth" -> R.string.sync_auth_error
            "network" -> R.string.sync_network_error
            "data" -> R.string.sync_data_error
            "storage" -> R.string.task_file_error
            "calendar" -> R.string.sync_calendar_error
            else -> if(key=="calendar" && !PlanCalendar(this).permitted()) R.string.sync_calendar_error else null
        }
        val at=prefs.getLong(key+"Time",0L)
        if(error!=null) note(group,tr(error),palette.error)
        else if(at==0L) note(group,tr(R.string.sync_pending))
        else note(group,tr(R.string.sync_last,DateTimeFormatter.ofPattern("MM-dd HH:mm").format(Instant.ofEpochMilli(at).atZone(plannerZone))),palette.success)
    }
    fun stop(group:LinearLayout,title:Int,explanation:Int,action:()->Unit) {
        entry(group,title) {
            alert().setTitle(tr(title)).setMessage(tr(explanation)).setNegativeButton(tr(R.string.cancel),null)
                .setPositiveButton(tr(title)) { _,_-> action() }.show()
        }
    }
    val cloud=group(R.string.sync_cloud)
    val versions=remotePrefs()
    if(settings.paired) {
        note(cloud,versions.getString("origin","").orEmpty(),ink)
        status(cloud,"cloud")
        switchRow(cloud,R.string.desktop_link,DesktopLink.enabled(this),R.id.desktop_link) { _,on ->
            planPrefs().edit().putBoolean("desktopLink",on).apply()
            DesktopLink.refresh(this,reset=true)
        }
        if(prefs.getBoolean("oldServer",false)) note(cloud,tr(R.string.relay_old_server),palette.error)
        else note(cloud,tr(R.string.desktop_link_hint))
        switchRow(cloud,R.string.desktop_brief,DesktopBrief.generation(this)!=null,R.id.desktop_brief) { _,on ->
            DesktopBrief.enable(this,on)
        }
        note(cloud,tr(R.string.desktop_brief_hint))
        if(DesktopBrief.generation(this)!=null && (prefs.contains("briefError") || prefs.contains("briefTime"))) status(cloud,"brief")
        var copying=false
        entry(cloud,R.string.sync_copy_link,icon="pairLink") {
            if(!copying) {
                copying=true
                copyPairLink { copying=false }
            }
        }
        stop(cloud,R.string.sync_disconnect,R.string.sync_keep) { syncTask { PlanSync.pair(applicationContext,"","") } }
        val conflicts=versions.all.keys.filter { it.startsWith("conflict/") }.sorted()
        if(conflicts.isNotEmpty()) {
            val section=group(R.string.sync_conflicts)
            for(key in conflicts) {
                val raw=versions.getString(key,null) ?: continue
                val k=LocalDate.parse(key.substringAfter("/"))
                quietAction(k.toString(),section,tint=palette.error) { resolvePlan(k,raw) }
            }
        }
    } else {
        entry(cloud,R.string.sync_scan,icon="scan") {
            startActivity(Intent(this,PairScannerActivity::class.java))
        }
        entry(cloud,R.string.sync_paste_link,icon="pairLink") {
            val clip=getSystemService(ClipboardManager::class.java).primaryClip
            importPairLink(clip?.getItemAt(0)?.text?.toString().orEmpty().trim())
        }
        entry(cloud,R.string.sync_pair,icon="lock") {
            openSyncFile(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"),PAIR_PLAN)
        }
        note(cloud,tr(R.string.sync_help))
    }
    val calendar=group(R.string.sync_calendar)
    if(cal==null) {
        entry(calendar,R.string.sync_connect,icon="calendar") {
            if(PlanCalendar(this).permitted()) calendarGranted()
            else requestPermissions(PlanCalendar.permissions,CALENDAR_PERMISSION)
        }
        note(calendar,tr(R.string.sync_cal_help))
    } else {
        note(calendar,cal.label(this),ink)
        status(calendar,"calendar")
        if(!PlanCalendar(this).permitted()) entry(calendar,R.string.sync_connect) {
            requestPermissions(PlanCalendar.permissions,CALENDAR_PERMISSION)
        }
        stop(calendar,R.string.sync_calendar_off,R.string.sync_calendar_keep) { syncTask { PlanSync.calendar(applicationContext,null) } }
    }
    if(cal!=null || settings.paired) button(tr(R.string.sync_now),primary=true) { PlanSync.push(this); toast(tr(R.string.sync_work)) }
    entry(group(R.string.sync_ics),R.string.sync_all) { exportCalendar(null) }
    note(content,tr(R.string.sync_scope))
}

internal fun MainActivity.importPairLink(text:String) {
    if(settings.paired) { toast(tr(R.string.sync_already_paired)); return }
    val invitation=PairInvitation.fromLink(text)
    if(invitation==null) { toast(tr(R.string.sync_invalid_link)); return }
    confirmInvitation(invitation,{}) { toast(tr(R.string.sync_connecting)) }
}

private fun MainActivity.copyPairLink(done:()->Unit) {
    thread(name="copy-pair-link") {
        var error=R.string.sync_scan_failed
        val link=try {
            readCredential {
                try { PlanRemote(settings.planProfile).issueLink() }
                catch(_:UpdateSyncServer) { error=R.string.sync_update_server; null }
                catch(_:InvalidPair) { error=R.string.sync_auth_error; null }
            }
        } catch(_:JSONException) { null }
        runOnUiThread {
            done()
            if(isFinishing || isDestroyed || !hasWindowFocus() || !settings.paired) return@runOnUiThread
            if(link==null) { toast(tr(error)); return@runOnUiThread }
            val clip=ClipData.newPlainText(tr(R.string.sync_copy_link),link)
            clip.description.extras=PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE",true) }
            getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            toast(tr(R.string.sync_link_copied))
        }
    }
}

private fun MainActivity.syncTask(action:()->Unit) {
    thread(name="plan-settings") {
        val ok=calendarOperation { readCredential(action) }!=null
        runOnUiThread { if(!isFinishing && !isDestroyed && !ok) toast(tr(R.string.task_file_error)) }
    }
}

private fun MainActivity.resolvePlan(k:LocalDate,raw:String) {
    val b=Store(this).use { it.book(k) }
    val phone=b.day(k).slots
    val server=RemotePlan.parse(JSONObject(raw))
    fun describe(list:List<Slot>,names:Map<String,String>)=list.joinToString("\n") { s ->
        s.range()+"  "+s.title.ifBlank { names[s.project] ?: s.project }
    }.ifBlank { tr(R.string.sync_none) }
    fun keep(remote:Boolean)=syncTask {
        if(!PlanSync.resolve(applicationContext,k,phone,raw,remote)) runOnUiThread { toast(tr(R.string.sync_changed)) }
    }
    val body=tr(R.string.sync_choose)+"\n\n"+tr(R.string.sync_phone)+"\n"+
        describe(phone,b.projects.associate { it.id to it.title(this) })+"\n\n"+tr(R.string.sync_server)+"\n"+describe(server.slots,server.names)
    alert().setTitle(k.toString()).setMessage(body).setPositiveButton(tr(R.string.sync_phone)) { _,_-> keep(false) }
        .setNeutralButton(tr(R.string.sync_server)) { _,_-> keep(true) }.setNegativeButton(tr(R.string.cancel),null).show()
}

internal fun MainActivity.calendarGranted() {
    val api=PlanCalendar(applicationContext)
    if(!api.permitted()) { toast(tr(R.string.sync_calendar_error)); return }
    if(planPrefs().target()!=null) { PlanSync.push(this); return }
    thread(name="writable-calendars") {
        val targets=calendarOperation { api.writable() }
        runOnUiThread {
            if(isFinishing || isDestroyed) return@runOnUiThread
            if(targets==null) { toast(tr(R.string.sync_calendar_error)); return@runOnUiThread }
            val labels=listOf(tr(R.string.sync_create))+targets.map { it.label(this) }
            alert().setTitle(tr(R.string.sync_connect)).setItems(labels.toTypedArray()) { _,i->
                alert().setTitle(tr(R.string.sync_calendar)).setMessage(tr(R.string.sync_target,labels[i]))
                    .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.sync_enable)) { _,_->
                        syncTask { PlanSync.calendar(applicationContext,if(i==0) api.local() else targets[i-1]) }
                    }.show()
            }.setNegativeButton(tr(R.string.cancel),null).show()
        }
    }
}

private fun MainActivity.openSyncFile(intent:Intent,code:Int) {
    try { startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE),code) }
    catch(_:ActivityNotFoundException) { toast(tr(R.string.task_file_error)) }
}

internal fun MainActivity.exportCalendar(k:LocalDate?) {
    if(Store(this).use { it.book(k).planEvents(k).isEmpty() }) { toast(tr(R.string.sync_no_events)); return }
    planPrefs().edit().putString("exportDate",k?.toString()).apply()
    openSyncFile(Intent(Intent.ACTION_CREATE_DOCUMENT).setType("text/calendar")
        .putExtra(Intent.EXTRA_TITLE,"StillBrief-"+(k?.toString() ?: "plans")+".ics"),EXPORT_CALENDAR)
}

internal fun MainActivity.syncFile(code:Int,uri:Uri) {
    if(uri.scheme!="content") { toast(tr(R.string.task_file_error)); return }
    val app=applicationContext
    fun display(block:()->Unit)=runOnUiThread { if(!isDestroyed && !isFinishing) block() }
    thread(name="plan-document") {
        if(code==PAIR_PLAN) {
            val pair=try {
                readCredential {
                    val raw=app.contentResolver.openInputStream(uri)?.limitedText(16384) ?: throw IOException()
                    raw to PlanRemote(raw).origin
                }
            } catch(_:JSONException) { null } catch(_:SecurityException) { null }
            display {
                if(pair==null) { toast(tr(R.string.sync_file_error)); return@display }
                alert().setTitle(tr(R.string.sync_cloud)).setMessage(tr(R.string.sync_share)+"\n\n"+pair.second)
                    .setNegativeButton(tr(R.string.cancel),null).setPositiveButton(tr(R.string.sync_enable)) { _,_->
                        syncTask { PlanSync.pair(app,pair.first,pair.second) }
                    }.show()
            }
        } else {
            val ok=calendarOperation {
                val date=app.planPrefs().getString("exportDate",null)?.let { LocalDate.parse(it) }
                val plans=Store(app).use { it.book(date) }.planEvents(date) { it.title(this) }
                val output=app.contentResolver.openOutputStream(uri,"wt") ?: throw IOException()
                output.bufferedWriter().use { it.write(ICalendar.render(plans)) }
            }
            display { toast(tr(if(ok==null) R.string.task_file_error else R.string.task_saved)) }
        }
    }
}
