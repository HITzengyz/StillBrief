package com.focusinbox.app

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.*
import java.util.concurrent.TimeUnit

class FocusApp : Application() {
    override fun attachBaseContext(base: Context) { super.attachBaseContext(LocaleHelper.wrap(base)) }
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) { super.onConfigurationChanged(newConfig); LocaleHelper.current(this); FocusWidgets.refresh(this) }
    override fun onCreate() {
        super.onCreate()
        LocaleHelper.initialize(this)
        LocalNotifier.ensureChannel(this)
        val wasRunning=Store(this).use { db ->
            db.recover()
            db.prune()
            db.timer().state=="RUNNING"
        }
        // A cold start may be the widget's Start broadcast. Publish its committed state, not an idle frame.
        TimerEngine.restore(this,updateWidgets=wasRunning)
        if(Settings(this).paired && Store(this).use { it.relayPending()!=null }) pushRelay(this)
    }
}
object BatchEngine {
    fun trigger(c: Context,expectedToken: Long?=null) {
        Store(c).use { it.createBatch(expectedToken=expectedToken) }
        TimerEngine.restore(c)
    }
    fun enqueue(c: Context,id: Long,retry: Boolean=false) {
        val batch=Store(c).use { it.get(id) } ?: return
        if(batch.state=="WAITING_RETRY") {
            enqueueAnalysisRetry(c,id)
            return
        }
        val request=OneTimeWorkRequestBuilder<BatchWorker>().setInputData(workDataOf("id" to id,"manual" to retry))
        if(android.os.Build.VERSION.SDK_INT>=31 && (batch.instantKey.isNotEmpty() || batch.direct))
            request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        WorkManager.getInstance(c).enqueueUniqueWork("batch-$id",if(retry) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP,request.build())
        FocusWidgets.refresh(c)
    }
    // Only retries need connectivity. The first pass can still discard an empty batch offline.
    fun enqueueAnalysisRetry(c: Context,id: Long,newCycle: Boolean=false) {
        val request=OneTimeWorkRequestBuilder<BatchWorker>()
            .setInputData(workDataOf("id" to id, "analysisRetry" to true))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(30,TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL,1,TimeUnit.MINUTES)
            .build()
        val policy=if(newCycle) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.KEEP
        WorkManager.getInstance(c).enqueueUniqueWork("analysis-retry-$id",policy,request)
    }
    fun resume(c: Context) { Store(c).use { it.claimableBatches().forEach { b -> enqueue(c,b.id) } } }
    fun retry(c: Context,id: Long,target: DeliveryTarget?=null) { if(Store(c).use { it.retry(id,target) }) enqueue(c,id,true) }
}
class BatchWorker(c: Context,p: WorkerParameters) : Worker(c,p) {
    private companion object { const val MAX_AUTO_RETRIES = 3 }
    override fun doWork(): Result {
        val autoRetry=inputData.getBoolean("analysisRetry",false)
        val analyzing=if(autoRetry) "RETRY_ANALYZING" else "ANALYZING"
        val id=inputData.getLong("id",0)
        val s=Settings(applicationContext)
        var frozen: RunConfig?=null
        try { Store(applicationContext).use { db ->
            var b=db.get(id)?:return Result.success()
            // A stopped network-constrained worker may still be unwinding its HTTP call.
            if(autoRetry && b.state=="RETRY_ANALYZING") return Result.retry()
            val claimed=db.claimAnalysis(id,autoRetry)
            if(claimed!=null) {
                FocusWidgets.refresh(applicationContext)
                try {
                    val candidates=NotificationCandidates.prepare(claimed)
                    val selected=if(candidates.isEmpty()) Selection(emptySet(),"") else {
                        val config=s.snapshot(b.target); frozen=config
                        demand(config.enabled,ErrorCode.CLOUD_DISABLED)
                        Network.analyze(config.ai,candidates)
                    }
                    db.saveAnalysis(id,analyzing,selected)
                } catch(e: Exception) {
                    // No exception body or server response is logged or persisted (it may contain content/secrets).
                    val message=when(e) { is AppFailure -> e.code.encoded(e.number); is RemoteFailure -> e.code.encoded(e.number); else -> ErrorCode.ANALYSIS_FAILED.encoded() }
                    if(e is RemoteFailure && e.code==ErrorCode.NETWORK && (!autoRetry || runAttemptCount<MAX_AUTO_RETRIES-1)) {
                        if(db.transition(id,analyzing,"WAITING_RETRY")) {
                            if(autoRetry) return Result.retry()
                            BatchEngine.enqueueAnalysisRetry(applicationContext,id,newCycle=true)
                        }
                    } else {
                        db.transition(id,analyzing,"FAILED",error=message)
                    }
                    return Result.success()
                }
            }
            b=db.get(id)?:return Result.success()
            val manual=inputData.getBoolean("manual",false)
            if(b.state=="READY" && db.claimDelivery(b,manual)) {
                DesktopBrief.enqueue(applicationContext,b)
                try {
                    val sent=if(b.instantKey.isNotEmpty()) {
                        CodeDelivery.send(b,s)
                        true
                    } else {
                        val config=frozen ?: s.snapshot(b.target)
                        demand(s.enabled && config.enabled,ErrorCode.CLOUD_DISABLED)
                        if(b.urgentNow && !manual) demand(s.urgentAlerts,ErrorCode.CLOUD_DISABLED)
                        DeliveryDispatcher.send(b,config,
                            local={ batchId,message,language -> LocalNotifier.post(applicationContext,batchId,message,language,urgent=b.urgentNow) },
                            feishu={ snapshot,message -> Network.send(snapshot,message) })
                    }
                    db.transition(id,"SENDING",if(sent) "DONE" else "EMPTY")
                } catch(e: Exception) {
                    val uncertain=DeliveryDispatcher.failureState(b.target,e)=="UNCERTAIN"
                    if(!uncertain && b.urgentNow && db.deferUrgent(id)) return Result.success()
                    db.transition(id,"SENDING",if(uncertain) "UNCERTAIN" else "SEND_FAILED",error=when {
                        uncertain -> ErrorCode.SEND_UNCERTAIN.encoded()
                        e is RemoteFailure -> e.code.encoded(e.number)
                        e is AppFailure -> e.code.encoded(e.number)
                        b.target==DeliveryTarget.LOCAL -> ErrorCode.LOCAL_SEND_FAILED.encoded()
                        else -> ErrorCode.SEND_CONFIG.encoded()
                    })
                }
            }
        }
        } finally { FocusWidgets.refresh(applicationContext) }
        return Result.success()
    }
}
object TimerEngine {
    private fun pending(c: Context,token: Long=0)=PendingIntent.getBroadcast(c,1,Intent(c,TimerReceiver::class.java).setData(android.net.Uri.parse("focusinbox://timer/$token")).putExtra("token",token),PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    fun exact(c: Context): Boolean = android.os.Build.VERSION.SDK_INT<31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    private fun cancel(c: Context,token: Long) {
        c.getSystemService(AlarmManager::class.java).cancel(pending(c,token))
        TimerBackupJob.cancel(c,token)
        WorkManager.getInstance(c).cancelUniqueWork("focus-timer-$token")
    }
    @Synchronized internal fun desktop(c:Context,command:org.json.JSONObject):String =
        relay(c,org.json.JSONObject().put("focus",command).put("history",org.json.JSONArray()))
    @Synchronized internal fun relay(c:Context,snapshot:org.json.JSONObject):String {
        val result=Store(c).use { db ->
            val old=db.timer()
            val ack=db.applyRelay(snapshot)
            val next=db.timer()
            if(old.token!=next.token) {
                cancel(c,old.token); schedule(c,next); BatchEngine.resume(c); FocusWidgets.refresh(c)
            }
            ack
        }
        return result
    }
    @Synchronized internal fun startLoop(c: Context) {
        val settings=Settings(c)
        val timer=Store(c).use { db ->
            if(db.timer().state!="IDLE") return
            db.startFocus(settings.minutes,FocusMode.LOOP,limit=settings.focusLimit)
        }
        schedule(c,timer); BatchEngine.resume(c); FocusWidgets.refresh(c)
    }
    @Synchronized internal fun agendaChanged(c:Context) {
        val now=System.currentTimeMillis()
        Store(c).use { db ->
            val old=db.timer()
            AgendaAlarm.arm(c,db.applyAgenda(now,Settings(c).minutes))
            val t=db.timer()
            if(old.token!=t.token) {
                cancel(c,old.token); schedule(c,t); BatchEngine.resume(c)
            }
        }
        plannerRevision.incrementAndGet()
        FocusWidgets.refresh(c)
    }
    @Synchronized internal fun task(c: Context,action: TaskAction,project: String,expected: String?,label:String="",event:DatedSlot?=null): Boolean {
        val changed=Store(c).use { db ->
            val old=db.timer()
            val now=System.currentTimeMillis()
            val applied=db.transaction {
                if(event!=null && (db.agenda(now).current!=event || event.slot.project!=project)) false
                else db.taskCommand(action,project,expected,Settings(c).minutes,now,label)
            }
            val next=db.timer()
            if(old.token!=next.token) {
                cancel(c,old.token)
                schedule(c,next)
                BatchEngine.resume(c)
            }
            applied
        }
        FocusWidgets.refresh(c)
        return changed
    }
    @Synchronized fun start(c: Context,durationMinutes: Int?=null,expectedToken: Long?=null) {
        val old=Store(c).use { it.timer() }
        val s=Settings(c)
        val t=Store(c).use { it.startFocus(durationMinutes ?: s.minutes,s.focusMode,limit=s.focusLimit,expectedToken=expectedToken) }
        if(old.token!=t.token) cancel(c,old.token)
        schedule(c,t); BatchEngine.resume(c); FocusWidgets.refresh(c)
    }
    @Synchronized fun startPreset(c: Context,preset: FocusPreset): Boolean {
        val t=Store(c).use { db ->
            if(db.timer().state!="IDLE" || db.preset(preset.id)!=preset) return false
            db.startFocus(preset.minutes,preset.mode,preset=preset)
        }
        schedule(c,t); BatchEngine.resume(c); FocusWidgets.refresh(c)
        return true
    }
    @Synchronized fun setMode(c: Context,mode: FocusMode,limit: FocusLimit?=null) {
        val s=Settings(c)
        val (old,preset)=Store(c).use { it.timer() to it.activePreset() }
        if(preset==null) {
            s.focusMode=mode
            if(limit!=null) s.focusLimit=limit
        }
        val bound=limit ?: if(old.mode!=mode) (preset?.limit ?: s.focusLimit) else null
        val current=Store(c).use { it.changeFocusMode(mode,limit=bound) }
        if(old.token!=current.token) cancel(c,old.token)
        schedule(c,current); BatchEngine.resume(c); FocusWidgets.refresh(c)
    }
    @Synchronized fun pause(c: Context,expectedToken: Long?=null) {
        val old=Store(c).use { it.timer() }
        Store(c).use { it.pauseFocus(expectedToken=expectedToken) }
        cancel(c,old.token)
        schedule(c,Store(c).use { it.timer() }); BatchEngine.resume(c); FocusWidgets.refresh(c)
    }
    @Synchronized fun rest(c: Context,expectedToken: Long?=null) {
        val old=Store(c).use { it.timer() }
        Store(c).use { it.stopFocus(expectedToken=expectedToken) }
        cancel(c,old.token)
        schedule(c,Store(c).use { it.timer() }); BatchEngine.resume(c); FocusWidgets.refresh(c)
    }
    @Synchronized fun adjustRemaining(c: Context,minutes: Int): Boolean {
        val old=Store(c).use { it.timer() }
        val changed=Store(c).use { it.adjustRemaining(minutes) }
        cancel(c,old.token)
        schedule(c,Store(c).use { it.timer() }); BatchEngine.resume(c); FocusWidgets.refresh(c)
        return changed!=null
    }
    @Synchronized fun restore(c: Context,updateWidgets: Boolean=true,zoneChanged: Boolean=false) {
        val old=Store(c).use { it.timer() }
        val now=System.currentTimeMillis()
        val current=Store(c).use { db ->
            val nextBlock=db.applyAgenda(now,Settings(c).minutes)
            if(AgendaAlarm.edge!=nextBlock) plannerRevision.incrementAndGet()
            AgendaAlarm.arm(c,nextBlock)
            db.advanceTimer(now=now)
            val next=db.nextSchedule()
            if(next>0) {
                if(zoneChanged || next<=now) db.runSchedules(now,zoneChanged) { c.notificationAccess() && FocusWidgets.ready(c,it) }
                FocusSchedule.arm(c,db.nextSchedule())
            }
            db.timer()
        }
        if(old.token!=current.token) cancel(c,old.token)
        // Pre-2.0 used this one shared timer work name. It is never used for new rounds.
        WorkManager.getInstance(c).cancelUniqueWork("focus-timer")
        schedule(c,current); BatchEngine.resume(c)
        if(updateWidgets || (old.state=="IDLE" && current.state=="RUNNING")) FocusWidgets.updateAll(c)
    }
    private fun schedule(c: Context,t: Store.Timer) {
        if(t.alarmAt<=0) return
        val delay=(t.alarmAt-System.currentTimeMillis()).coerceAtLeast(0)
        scheduleWakeup(c,c.getSystemService(AlarmManager::class.java),t.alarmAt,pending(c,t.token))
        // WorkManager toggles its reschedule receiver when its queue goes from empty to nonempty.
        // That package change makes launchers discard the live widget and inflate its initial layout.
        if(TimerBackupJob.schedule(c,t,delay)) return
        WorkManager.getInstance(c).enqueueUniqueWork("focus-timer-${t.token}",ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<TimerWorker>().setInitialDelay(delay,TimeUnit.MILLISECONDS).setInputData(workDataOf("token" to t.token)).build())
    }
    @Synchronized fun finish(c: Context,token: Long,fromBackup: Boolean=false) {
        val changed=Store(c).use { it.advanceTimer(token) }
        if(changed) {
            if(!fromBackup) TimerBackupJob.cancel(c,token)
            schedule(c,Store(c).use { it.timer() })
            BatchEngine.resume(c)
        }
        // Publish before the timer worker/receiver completes, including stale callbacks.
        FocusWidgets.updateAll(c)
    }
}
class TimerWorker(c: Context,p: WorkerParameters): Worker(c,p) {
    override fun doWork(): Result { TimerEngine.finish(applicationContext,inputData.getLong("token",0)); return Result.success() }
}
class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context,i: Intent) {
        val result=goAsync(); val app=c.applicationContext; val token=i.getLongExtra("token",0)
        FocusWidgets.execute { try { TimerEngine.finish(app,token) } finally { result.finish() } }
    }
}
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context,i: Intent) {
        if(i.action!=Intent.ACTION_BOOT_COMPLETED) return
        val result=goAsync(); val app=c.applicationContext
        FocusWidgets.execute { try { TimerEngine.restore(app) } finally { result.finish() } }
    }
}
