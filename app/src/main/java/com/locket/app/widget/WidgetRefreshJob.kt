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
        LocketWidgetUpdater.setRefreshLoading(applicationContext, true)
        jobs[params.jobId] = CoroutineScope(Dispatchers.Main).launch {
            try {
                val connectivity = getSystemService(android.net.ConnectivityManager::class.java)
                val network = connectivity?.activeNetwork
                val online = network != null && connectivity?.getNetworkCapabilities(network)
                    ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                val success = online && kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                    LocketWidgetUpdater.refreshAll(applicationContext)
                } == true
                android.util.Log.i("LocketWidget", if (success) "Manual refresh complete" else "Manual refresh failed; tap to retry")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                android.util.Log.i("LocketWidget", "Manual refresh failed; tap to retry")
            } finally {
                if (jobs[params.jobId] === coroutineContext[Job]) {
                    jobs.remove(params.jobId)
                    LocketWidgetUpdater.setRefreshLoading(applicationContext, false)
                    jobFinished(params, false)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        LocketWidgetUpdater.setRefreshLoading(applicationContext, false)
        return false
    }

    override fun onDestroy() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        LocketWidgetUpdater.setRefreshLoading(applicationContext, false)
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
                val result = scheduler.schedule(JobInfo.Builder(IMMEDIATE, service)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    // Bound waiting for a connection; onStartJob checks connectivity again.
                    .setOverrideDeadline(15_000L).build())
                if (result == JobScheduler.RESULT_SUCCESS) {
                    LocketWidgetUpdater.setRefreshLoading(context, true)
                }
            }
        }

        fun cancel(context: Context) {
            WidgetRefreshReceiver.cancelAlarm(context)
            context.getSystemService(JobScheduler::class.java)?.apply { cancel(PERIODIC); cancel(IMMEDIATE) }
            LocketWidgetUpdater.setRefreshLoading(context, false)
        }
    }
}
