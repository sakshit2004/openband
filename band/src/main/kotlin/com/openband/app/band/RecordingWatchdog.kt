package com.openband.app.band

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent

private const val JOB_ID = 0x0B4D

/** Checks about every 15 minutes that recording still runs, because some phones kill background apps. */
class RecordingWatchdog : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Band.get(this).resumeRecording()
        return false
    }

    override fun onStopJob(params: JobParameters) = false

    internal companion object {
        fun schedule(context: Context) {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, RecordingWatchdog::class.java))
                .setPeriodic(15 * 60_000L)
                .setPersisted(true)
                .build()
            context.getSystemService(JobScheduler::class.java).schedule(job)
        }

        fun cancel(context: Context) = context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }
}

/** Resumes recording and the alarm after a phone restart, app update or change of the clock. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val band = Band.get(context)
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                band.resumeRecording()
                band.alarmHaptics.reschedule()
            }
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED -> band.alarmHaptics.reschedule()
        }
    }
}
