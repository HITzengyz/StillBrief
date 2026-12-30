package com.focusinbox.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle

/** A second deadline callback, independent of AlarmManager. Its component stays enabled. */
class TimerBackupJob : JobService() {
    companion object {
        // WorkManager allocates nonnegative job IDs. Adjacent rounds must not replace a running callback.
        private fun jobId(token: Long) = token.toInt() or Int.MIN_VALUE

        fun schedule(context: Context, timer: Store.Timer, delay: Long): Boolean {
            val jobs = context.getSystemService(JobScheduler::class.java)
            val id = jobId(timer.token)
            if (jobs.getPendingJob(id)?.extras?.getLong("token") == timer.token) return true
            val job = JobInfo.Builder(id, ComponentName(context, TimerBackupJob::class.java))
                .setExtras(PersistableBundle().apply { putLong("token", timer.token) })
                .setMinimumLatency(delay)
                .setPersisted(true)
                .build()
            return jobs.schedule(job) == JobScheduler.RESULT_SUCCESS
        }

        fun cancel(context: Context, token: Long) {
            val jobs = context.getSystemService(JobScheduler::class.java)
            val id = jobId(token)
            if (jobs.getPendingJob(id)?.extras?.getLong("token") == token) jobs.cancel(id)
        }
    }

    override fun onStartJob(params: JobParameters): Boolean {
        FocusWidgets.execute {
            try { TimerEngine.finish(this, params.extras.getLong("token"), fromBackup=true) }
            finally { jobFinished(params, false) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
