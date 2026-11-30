package com.locket.app.widget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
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
        val owner = session.currentUser.uid
        if (!WidgetRefreshReceiver.hasWidgets(app) || !session.isLoggedIn ||
            owner.isBlank() || params.extras.getString(OWNER) != owner) {
            LocketWidgetUpdater.setRefreshLoading(app, false)
            return false
        }
        if (automatic) {
            if (!isScreenInteractive(app)) {
                android.util.Log.i("LocketWidget", "FCM refresh skipped: screen off at execution")
                return false
            }
            val now = System.currentTimeMillis()
            val previous = session.readAux(owner, LAST_AUTO_ATTEMPT)?.toLongOrNull() ?: 0L
            if (now - previous in 0L until AUTO_MIN_GAP_MS) return false
            if (params.extras.getBoolean(CATCH_UP) && !catchUpDue(app, owner, now)) return false
            session.writeAux(owner, LAST_AUTO_ATTEMPT, now.toString())
        } else {
            LocketWidgetUpdater.setRefreshLoading(app, true)
        }
        val generation = pendingGeneration(owner)
        val source = if (!automatic) "manual" else if (params.extras.getBoolean(CATCH_UP)) "screen-on" else "fcm"
        android.util.Log.i("LocketWidget", "Widget refresh started; source=$source")
        jobs[params.jobId] = CoroutineScope(Dispatchers.Main).launch {
            try {
                val connectivity = getSystemService(android.net.ConnectivityManager::class.java)
                val network = connectivity?.activeNetwork
                val online = network != null && connectivity?.getNetworkCapabilities(network)
                    ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                val success = online && kotlinx.coroutines.withTimeoutOrNull(60_000L) {
                    LocketWidgetUpdater.refreshAll(applicationContext, automatic = automatic)
                } == true
                if (success && session.isLoggedIn && session.currentUser.uid == owner &&
                    WidgetRefreshReceiver.hasWidgets(app)) {
                    markSuccessful(app, owner, generation)
                }
                android.util.Log.i("LocketWidget", "Widget refresh source=$source success=$success")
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
        private const val OWNER = "owner"
        private const val CATCH_UP = "screen_on_catch_up"
        private const val LAST_SUCCESS = "widget_last_successful_refresh"
        private const val CATCH_UP_GAP_MS = 8 * 60 * 1000L
        // Process-local pending state: never resurrect the process just for screen-on.
        private var pendingOwner: String? = null
        private var generation = 0L
        private var screenReceiver: BroadcastReceiver? = null

        @Synchronized
        private fun clearPending(context: Context) {
            pendingOwner = null
            generation++
            screenReceiver?.let { receiver ->
                runCatching { context.applicationContext.unregisterReceiver(receiver) }
            }
            screenReceiver = null
        }

        @Synchronized
        private fun rememberTick(app: LocketApplication, owner: String) {
            if (pendingOwner != owner) clearPending(app)
            pendingOwner = owner
            generation++
            if (screenReceiver != null) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action == Intent.ACTION_SCREEN_ON) onScreenOn(app)
                }
            }
            try {
                ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_SCREEN_ON),
                    ContextCompat.RECEIVER_NOT_EXPORTED)
                screenReceiver = receiver
            } catch (_: Exception) {
                android.util.Log.w("LocketWidget", "Screen-on catch-up receiver unavailable")
            }
        }

        @Synchronized
        private fun pendingGeneration(owner: String): Long? =
            generation.takeIf { pendingOwner == owner }

        private fun catchUpDue(app: LocketApplication, owner: String, now: Long): Boolean {
            val previous = app.sessionManager.readAux(owner, LAST_SUCCESS)?.toLongOrNull()
                ?: app.sessionManager.readAux(owner, LAST_AUTO_ATTEMPT)?.toLongOrNull()
                ?: 0L
            return now - previous !in 0L until CATCH_UP_GAP_MS
        }

        @Synchronized
        private fun markSuccessful(app: LocketApplication, owner: String, startedGeneration: Long?) {
            if (!app.sessionManager.isLoggedIn || app.sessionManager.currentUser.uid != owner) return
            app.sessionManager.writeAux(owner, LAST_SUCCESS, System.currentTimeMillis().toString())
            // A newer FCM signal during the job must not be lost.
            if (pendingOwner == owner && startedGeneration == generation) clearPending(app)
        }

        @Synchronized
        private fun onScreenOn(app: LocketApplication) {
            val session = app.sessionManager
            val owner = pendingOwner ?: return
            if (!session.isLoggedIn || session.currentUser.uid != owner ||
                !WidgetRefreshReceiver.hasWidgets(app)) {
                clearPending(app)
                return
            }
            if (catchUpDue(app, owner, System.currentTimeMillis())) {
                scheduleInternal(app, immediate = true, automatic = true, catchUp = true)
            }
        }
        private const val LAST_AUTO_ATTEMPT = "widget_last_fcm_attempt"
        private const val AUTO_MIN_GAP_MS = 5 * 60 * 1000L

        private fun isScreenInteractive(context: Context): Boolean =
            context.getSystemService(PowerManager::class.java)?.isInteractive == true

        @Synchronized
        fun schedule(context: Context, immediate: Boolean = false, automatic: Boolean = false) {
            scheduleInternal(context, immediate, automatic, catchUp = false)
        }

        private fun scheduleInternal(context: Context, immediate: Boolean, automatic: Boolean, catchUp: Boolean) {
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
            val owner = session.currentUser.uid
            if (!session.isLoggedIn || owner.isBlank()) {
                clearPending(app)
                return
            }
            if (automatic && !catchUp) rememberTick(app, owner)
            if (catchUp && (pendingOwner != owner || !catchUpDue(app, owner, System.currentTimeMillis()))) return
            // Never stack another job behind an already scheduled or running refresh.
            if (scheduler.getPendingJob(IMMEDIATE) != null) return
            if (automatic) {
                if (!isScreenInteractive(context)) {
                    android.util.Log.i("LocketWidget", "FCM refresh deferred: screen off")
                    return
                }
                val previous = session.readAux(session.currentUser.uid, LAST_AUTO_ATTEMPT)?.toLongOrNull() ?: 0L
                if (System.currentTimeMillis() - previous in 0L until AUTO_MIN_GAP_MS) return
            }
            val builder = JobInfo.Builder(IMMEDIATE, service)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setExtras(PersistableBundle().apply {
                    putBoolean(AUTOMATIC, automatic)
                    putString(OWNER, owner)
                    putBoolean(CATCH_UP, catchUp)
                })
            if (automatic) {
                // Screen-on catch-up uses the user's own wake time rather than a common cron tick.
                // No deadline: never bypass background network constraints.
                if (!catchUp) builder.setMinimumLatency(Random.nextLong(0L, 60_001L))
            } else {
                builder.setOverrideDeadline(15_000L)
            }
            val result = scheduler.schedule(builder.build())
            if (result == JobScheduler.RESULT_SUCCESS) {
                if (!automatic) LocketWidgetUpdater.setRefreshLoading(context, true)
                android.util.Log.i("LocketWidget", "Widget refresh enqueued; automatic=$automatic; catchUp=$catchUp")
            } else {
                android.util.Log.w("LocketWidget", "Widget refresh not scheduled; automatic=$automatic")
            }
        }

        @Synchronized
        fun cancel(context: Context) {
            clearPending(context)
            WidgetRefreshReceiver.cancelAlarm(context)
            context.getSystemService(JobScheduler::class.java)?.apply { cancel(PERIODIC); cancel(IMMEDIATE) }
            LocketWidgetUpdater.setRefreshLoading(context, false)
        }
    }
}
