package com.locket.app.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Network-constrained one-shot refresh. Only manual widget taps enqueue network work. */
class WidgetRefreshJob : JobService() {
    private val jobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        jobs[params.jobId] = CoroutineScope(Dispatchers.Main).launch {
            val success = try { LocketWidgetUpdater.refreshAll(applicationContext) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { false }
            jobs.remove(params.jobId)
            android.util.Log.i("LocketWidget", if (success) "Manual refresh complete" else "Manual refresh failed; tap to retry")
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        return false
    }

    override fun onDestroy() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        super.onDestroy()
    }

    companion object {
        private const val PERIODIC = 41201
        private const val IMMEDIATE = 41202
        fun schedule(context: Context, immediate: Boolean = false) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val service = ComponentName(context, WidgetRefreshJob::class.java)
            // Cancel legacy automatic scheduling on upgrade.
            scheduler.cancel(PERIODIC)
            WidgetRefreshReceiver.cancelAlarm(context)
            if (!WidgetRefreshReceiver.hasWidgets(context)) {
                cancel(context)
                return
            }
            if (immediate && scheduler.getPendingJob(IMMEDIATE) == null) {
                scheduler.schedule(JobInfo.Builder(IMMEDIATE, service)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setOverrideDeadline(15_000L).build())
            }
        }

        fun cancel(context: Context) {
            WidgetRefreshReceiver.cancelAlarm(context)
            context.getSystemService(JobScheduler::class.java)?.apply { cancel(PERIODIC); cancel(IMMEDIATE) }
        }
    }
}
