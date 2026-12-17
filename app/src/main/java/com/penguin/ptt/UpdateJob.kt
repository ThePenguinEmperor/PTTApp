package com.penguin.ptt

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context

/** Looks for an update a few times a day, at a moment Android picks to save battery, and reminds of a postponed one. */
class UpdateJob : JobService() {

    companion object {
        private const val ID = 1
        private const val REMIND_ID = 2
        private const val EVERY_MS = 6 * 3600000L

        /** Schedules the check once; it stays scheduled after a reboot. */
        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(ID) != null) {
                return
            }
            scheduler.schedule(JobInfo.Builder(ID, ComponentName(context, UpdateJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true)
                .setPeriodic(EVERY_MS)
                .setPersisted(true)
                .build())
        }

        /** Notifies about the downloaded build after waitMs. */
        fun remind(context: Context, waitMs: Long) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            scheduler.schedule(JobInfo.Builder(REMIND_ID, ComponentName(context, UpdateJob::class.java))
                .setMinimumLatency(waitMs)
                .setOverrideDeadline(waitMs + waitMs / 10)
                .setPersisted(true)
                .build())
        }
    }

    // region job
    override fun onStartJob(params: JobParameters): Boolean {
        if (params.jobId == REMIND_ID) {
            Updater.notifyReady(applicationContext)
            return false
        }
        Updater(applicationContext).check(true) { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        return false
    }
    // endregion job
}
