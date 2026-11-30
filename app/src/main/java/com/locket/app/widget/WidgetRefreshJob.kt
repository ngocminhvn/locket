package com.locket.app.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.PersistableBundle
import android.os.PowerManager
import com.locket.app.LocketApplication
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Network-constrained one-shot refresh, triggered by a manual tap or private FCM cron. */
class WidgetRefreshJob : JobService() {
    private val jobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        val automatic = params.extras.getBoolean(AUTOMATIC)
        val app = application as LocketApplication
        val session = app.sessionManager
        if (!WidgetRefreshReceiver.hasWidgets(app) || !session.isLoggedIn ||
            session.currentUser.uid.isBlank()) {
            LocketWidgetUpdater.setRefreshLoading(app, false)
            return false
        }
        if (automatic) {
            if (!isScreenInteractive(app)) {
                android.util.Log.i("LocketWidget", "FCM refresh skipped: screen off at execution")
                return false
            }
            val now = System.currentTimeMillis()
            val owner = session.currentUser.uid
            val previous = session.readAux(owner, LAST_AUTO_ATTEMPT)?.toLongOrNull() ?: 0L
            if (now - previous in 0L until AUTO_MIN_GAP_MS) return false
            session.writeAux(owner, LAST_AUTO_ATTEMPT, now.toString())
        } else {
            LocketWidgetUpdater.setRefreshLoading(app, true)
        }
        android.util.Log.i("LocketWidget", if (automatic) "FCM refresh started" else "Manual refresh started")
        jobs[params.jobId] = CoroutineScope(Dispatchers.Main).launch {
            try {
                val connectivity = getSystemService(android.net.ConnectivityManager::class.java)
                val network = connectivity?.activeNetwork
                val online = network != null && connectivity?.getNetworkCapabilities(network)
                    ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                val success = online && kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                    LocketWidgetUpdater.refreshAll(applicationContext, automatic = automatic)
                } == true
                android.util.Log.i("LocketWidget", "Widget refresh source=${if (automatic) "fcm" else "manual"} success=$success")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                android.util.Log.w("LocketWidget", "Widget refresh failed; automatic=$automatic")
            } finally {
                if (jobs[params.jobId] === coroutineContext[Job]) {
                    jobs.remove(params.jobId)
                    if (!automatic) LocketWidgetUpdater.setRefreshLoading(applicationContext, false)
                    jobFinished(params, false)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        if (!params.extras.getBoolean(AUTOMATIC)) LocketWidgetUpdater.setRefreshLoading(applicationContext, false)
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
        private const val AUTOMATIC = "automatic"
        private const val LAST_AUTO_ATTEMPT = "widget_last_fcm_attempt"
        private const val AUTO_MIN_GAP_MS = 5 * 60 * 1000L

        private fun isScreenInteractive(context: Context): Boolean =
            context.getSystemService(PowerManager::class.java)?.isInteractive == true

        @Synchronized
        fun schedule(context: Context, immediate: Boolean = false, automatic: Boolean = false) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val service = ComponentName(context, WidgetRefreshJob::class.java)
            // Cancel legacy automatic scheduling on upgrade.
            scheduler.cancel(PERIODIC)
            WidgetRefreshReceiver.cancelAlarm(context)
            if (!WidgetRefreshReceiver.hasWidgets(context)) {
                cancel(context)
                return
            }
            if (!immediate) return
            val app = context.applicationContext as LocketApplication
            val session = app.sessionManager
            if (!session.isLoggedIn || session.currentUser.uid.isBlank()) return
            // Never stack another job behind an already scheduled or running refresh.
            if (scheduler.getPendingJob(IMMEDIATE) != null) return
            if (automatic) {
                if (!isScreenInteractive(context)) {
                    android.util.Log.i("LocketWidget", "FCM refresh skipped: screen off")
                    return
                }
                val previous = session.readAux(session.currentUser.uid, LAST_AUTO_ATTEMPT)?.toLongOrNull() ?: 0L
                if (System.currentTimeMillis() - previous in 0L until AUTO_MIN_GAP_MS) return
            }
            val builder = JobInfo.Builder(IMMEDIATE, service)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setExtras(PersistableBundle().apply { putBoolean(AUTOMATIC, automatic) })
            if (automatic) {
                // Spread API requests across devices; respect Android's background quota.
                builder.setMinimumLatency(Random.nextLong(0L, 60_001L))
            } else {
                builder.setOverrideDeadline(15_000L)
            }
            val result = scheduler.schedule(builder.build())
            if (result == JobScheduler.RESULT_SUCCESS) {
                if (!automatic) LocketWidgetUpdater.setRefreshLoading(context, true)
                android.util.Log.i("LocketWidget", "Widget refresh enqueued; automatic=$automatic")
            } else {
                android.util.Log.w("LocketWidget", "Widget refresh not scheduled; automatic=$automatic")
            }
        }

        fun cancel(context: Context) {
            WidgetRefreshReceiver.cancelAlarm(context)
            context.getSystemService(JobScheduler::class.java)?.apply { cancel(PERIODIC); cancel(IMMEDIATE) }
            LocketWidgetUpdater.setRefreshLoading(context, false)
        }
    }
}
