package com.focusinbox.app

import android.content.Context
import android.os.Build
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import org.json.JSONException

class UrgentWorker(c: Context,p: WorkerParameters): Worker(c,p) {
    companion object {
        internal fun enqueue(c: Context,id: Long) {
            val request=OneTimeWorkRequestBuilder<UrgentWorker>().setInputData(workDataOf("noticeId" to id))
            if(Build.VERSION.SDK_INT>=31) request.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            WorkManager.getInstance(c).enqueueUniqueWork("urgent-$id",ExistingWorkPolicy.KEEP,request.build())
        }
    }

    override fun doWork(): Result {
        val id=inputData.getLong("noticeId",0L)
        val batch=Store(applicationContext).use { it.checkUrgency(id,Settings(applicationContext)) }
        if(batch!=null) BatchEngine.enqueue(applicationContext,batch)
        return Result.success()
    }
}

/** Never claim the original while waiting for a response. The usual round owns it on any failure. */
internal fun Store.checkUrgency(id: Long,s: Settings,now: ()->Long=System::currentTimeMillis,
    judge: (AiConfig,Notice,Long,Long,Boolean)->Boolean=Network::urgent): Long? {
    if(!s.enabled || !s.urgentAlerts) return null
    val at=now()
    val names=s.urgentNames
    val (timer,notice)=transaction {
        val t=timer()
        t to pendingUrgent(id,t,at,names)
    }
    val n=notice ?: return null
    val ai=readCredential { s.config(s.provider) } ?: return null
    val yes=try { judge(ai,n,at,timer.end,n.priority(names)) }
        catch(_: RemoteFailure) { false }
        catch(_: AppFailure) { false }
        catch(_: JSONException) { false }
    if(!yes || !s.enabled || !s.urgentAlerts) return null
    return confirmUrgent(id,timer.token,now(),s.urgentNames)
}
