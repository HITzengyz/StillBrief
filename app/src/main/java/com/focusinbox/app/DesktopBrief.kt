package com.focusinbox.app

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.work.*
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.GeneralSecurityException

// A new pairing or opt-out invalidates all queued work. WorkManager gets a
// batch ID and a random generation only, never message text or credentials.
internal object DesktopBrief {
    private const val GENERATION="briefGeneration"
    private const val ENABLED_AT="briefEnabledAt"
    private const val TAG="desktop-brief"
    fun generation(c:Context)=c.planPrefs().getString(GENERATION,null)
    fun enable(c:Context,on:Boolean) {
        c.planPrefs().edit().putString(GENERATION,if(on) newId() else null)
            .putLong(ENABLED_AT,if(on) System.currentTimeMillis() else 0L)
            .remove("briefError").remove("briefTime").apply()
        if(!on) WorkManager.getInstance(c).cancelAllWorkByTag(TAG)
        PlanSync.revision.incrementAndGet()
    }
    fun enqueue(c:Context,b:Batch) {
        val generation=generation(c) ?: return
        if(b.created<c.planPrefs().getLong(ENABLED_AT,0L)) return
        if(!Settings(c).paired || b.direct || b.instantKey.isNotEmpty() || b.message.isBlank()) return
        val request=OneTimeWorkRequestBuilder<DesktopBriefWorker>()
            .setInputData(workDataOf("id" to b.id,"generation" to generation))
            .addTag(TAG).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(c).enqueueUniqueWork("$TAG-$generation-"+b.id,ExistingWorkPolicy.KEEP,request)
    }
    fun payload(b:Batch,visible:List<Notice>,generation:String,now:Long,ideas:List<PlanSuggestion> = emptyList()):JSONObject? {
        if(b.direct || b.instantKey.isNotEmpty() || b.message.isBlank() || now-b.created !in 0L until 86400000L ||
            b.state !in setOf("SENDING","DONE","SEND_FAILED","UNCERTAIN")) return null
        val selected=b.ids.split(",").mapNotNull(String::toLongOrNull).toSet()
        val inputs=visible.filter { it.id in selected }
        if(selected.isEmpty() || inputs.size!=selected.size ||
            inputs.any { VerificationCodes.containsCode(it.title,it.body) } ||
            VerificationCodes.containsCode("",b.message)) return null
        val text=b.message.replace(Regex("[\\p{Cc}&&[^\n]]")," ").trim()
            .take(1200).dropLastWhile { it.isHighSurrogate() }
        val proposals=ideas.filter { it.title in text }.take(3)
        return JSONObject().put("id","$generation-"+b.id).put("at",b.created).put("text",text).apply {
            if(proposals.isNotEmpty()) put("suggestions",JSONArray().apply { proposals.forEach { put(it.json()) } })
        }
    }
}

class DesktopBriefWorker(c:Context,p:WorkerParameters):Worker(c,p) {
    override fun doWork():Result {
        val c=applicationContext
        val id=inputData.getLong("id",0)
        val key=inputData.getString("generation") ?: return Result.failure()
        val settings=Settings(c)
        fun active()=!isStopped && settings.paired && settings.enabled && DesktopBrief.generation(c)==key
        fun done(error:String?,result:Result):Result {
            if(active()) {
                c.planPrefs().edit().putString("briefError",error).apply {
                    if(error==null) putLong("briefTime",System.currentTimeMillis())
                }.apply()
                PlanSync.revision.incrementAndGet()
            }
            return result
        }
        if(!active()) return Result.success()
        return try {
            val profile=readCredential { settings.planProfile } ?: return done("auth",Result.failure())
            val payload=Store(c).use { db ->
                val b=db.get(id) ?: return Result.success()
                DesktopBrief.payload(b,db.visibleNotices(id),key,System.currentTimeMillis(),db.suggestions(id))
            } ?: return Result.success()
            if(!active()) return Result.success()
            val (status,response)=PlanRemote(profile).brief(payload)
            if(status==200 && response.optString("id")==payload.getString("id")) done(null,Result.success())
            else done("data",Result.failure())
        } catch(_:UpdateSyncServer) { done("old",Result.failure()) }
          catch(_:InvalidPair) { done("auth",Result.failure()) }
          catch(_:GeneralSecurityException) { done("auth",Result.failure()) }
          catch(_:JSONException) { done("data",Result.failure()) }
          catch(_:IllegalArgumentException) { done("data",Result.failure()) }
          catch(_:SQLiteException) { done("storage",Result.retry()) }
          catch(_:IOException) { done("network",Result.retry()) }
    }
}
