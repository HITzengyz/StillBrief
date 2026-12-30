package com.focusinbox.app

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class InboxListener : NotificationListenerService() {
    companion object { @Volatile var connected = false; const val MARKER = NotificationParser.MARKER
        fun shouldCollectPackage(source: String,own: String) = source!=own
    }
    override fun onListenerConnected() { connected=true; DesktopLink.refresh(this); FocusWidgets.refresh(this) }
    private fun disconnected() {
        if(!connected) return
        connected=false
        DesktopLink.refresh(this)
        Store(this).use { it.listenerInterrupted() }
        FocusWidgets.refresh(this)
    }
    override fun onListenerDisconnected() { disconnected(); requestRebind(android.content.ComponentName(this,InboxListener::class.java)) }
    override fun onDestroy() { disconnected(); super.onDestroy() }
    override fun onNotificationRemoved(sbn: StatusBarNotification) { Store(this).use { it.removeLatest(sbn.key) } }
    private fun testEchoes(): Set<String> = getSharedPreferences("testEchoes",MODE_PRIVATE)
        .all.values.filterIsInstance<String>().toSet()
    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if(!shouldCollectPackage(sbn.packageName,packageName)) return
        var timerChanged=false
        Store(this).use { db ->
            val before=db.timer()
            val settings=Settings(this)
            if(before.state=="IDLE" && !settings.codesActive) return
            val echoes=if(NotificationParser.isFeishu(sbn.packageName)) db.feishuEchoes()+testEchoes() else emptyList()
            val parsed=NotificationParser.parse(sbn.notification,sbn.packageName,android.provider.Telephony.Sms.getDefaultSmsPackage(this),echoes) ?: return
            val label=try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName,0)).toString() } catch(_: android.content.pm.PackageManager.NameNotFoundException) { sbn.packageName }
            val notice=Notice(key=sbn.key,pkg=sbn.packageName,app=label,title=parsed.title,body=parsed.body,at=System.currentTimeMillis(),kind=parsed.kind,hidden=parsed.hidden,summary=parsed.summary,sourceTime=sbn.postTime,ongoing=sbn.isOngoing,channelId=sbn.notification.channelId.orEmpty())
            val latest=NotificationParser.parse(sbn.notification,sbn.packageName,android.provider.Telephony.Sms.getDefaultSmsPackage(this),echoes,latestOnly=true)
            val codeNotice=latest?.let { notice.copy(title=it.title,body=it.body,hidden=it.hidden,sourceTime=it.sourceTime.takeIf { time -> time>0 } ?: sbn.postTime) }
            val code=if(codeNotice!=null && settings.codesActive && db.focusTarget()==DeliveryTarget.FEISHU && !codeNotice.hidden && !codeNotice.summary && VerificationCodes.fresh(codeNotice.sourceTime,notice.at)) VerificationCodes.extract(codeNotice.title,codeNotice.body) else null
            val immediate=if(code!=null && codeNotice!=null) db.queueCode(codeNotice,code,settings.language) else null
            val intake=if(immediate==null) db.receive(notice,codeNotice ?: notice.copy(hidden=true),settings.enabled,
                if(settings.urgentAlerts) settings.urgentNames else null,parsed.transcript) else null
            (immediate ?: intake?.immediate)?.let { BatchEngine.enqueue(this,it) }
            intake?.urgentId?.let { UrgentWorker.enqueue(this,it) }
            timerChanged=db.timer().token!=before.token
        }
        if(timerChanged) TimerEngine.restore(this)
        FocusWidgets.refresh(this)
    }
}
