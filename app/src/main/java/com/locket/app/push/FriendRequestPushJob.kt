package com.locket.app.push

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.job.JobWorkItem
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.locket.app.LocketApplication
import com.locket.app.MainActivity
import com.locket.app.api.LocketApiClient
import com.locket.app.model.FriendRequest
import kotlinx.coroutines.*

/** FCM is an invalidation signal; only authenticated inbox records can generate notifications. */
class FriendRequestPushJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.Main).launch {
            var retry = false
            try {
                var work = params.dequeueWork()
                while (work != null) {
                    if (!refresh()) {
                        retry = true
                        break
                    }
                    params.completeWork(work)
                    work = params.dequeueWork()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                retry = true
            }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return true
    }

    override fun onDestroy() {
        running?.cancel()
        super.onDestroy()
    }

    private suspend fun refresh(): Boolean {
        val app = application as LocketApplication
        val session = app.sessionManager
        val owner = session.currentUser.uid
        fun active() = session.isLoggedIn && owner.isNotBlank() && session.currentUser.uid == owner
        if (!active()) return true
        val api = LocketApiClient(
            getToken = { session.idToken.takeIf { active() } },
            getUid = { owner.takeIf { active() } },
            getRefreshToken = { session.refreshToken.takeIf { active() } },
            isTokenStale = { session.isTokenStale },
            tokenRefreshLock = session.tokenRefreshLock,
            replaceTokens = session::replaceTokens
        )
        if (!api.ensureFreshToken()) return !active()
        val requests = api.fetchIncomingFriendRequests().getOrNull() ?: return !active()
        currentCoroutineContext().ensureActive()
        if (!active()) return true
        val gson = Gson()
        val previous = session.readAux(owner, SEEN)?.let { raw ->
            runCatching { gson.fromJson<Set<String>>(raw, object : TypeToken<Set<String>>() {}.type) }.getOrNull()
        } ?: session.readAux(owner, "inbox")?.let { raw ->
            runCatching { gson.fromJson<List<FriendRequest>>(raw, object : TypeToken<List<FriendRequest>>() {}.type)
                .map { it.uid }.toSet() }.getOrNull()
        }.orEmpty()
        val current = requests.map { it.uid }.toSet()
        val manager = app.getSystemService(NotificationManager::class.java) ?: return false
        (previous - current).forEach { manager.cancel(tag(owner, it), NOTIFICATION_ID) }
        requests.filter { it.uid !in previous }.distinctBy { it.uid }.forEach {
            if (active()) notify(app, manager, owner, it)
        }
        if (active()) session.writeAux(owner, SEEN, gson.toJson(current))
        return true
    }

    companion object {
        private const val JOB_ID = 41205
        private const val NOTIFICATION_ID = 1
        private const val CHANNEL = "friend_requests"
        private const val SEEN = "push_friend_request_uids"

        private fun tag(owner: String, uid: String) = "friend-request:$owner:$uid"

        fun createChannel(context: Context) {
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Lời mời kết bạn", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Thông báo khi có lời mời kết bạn Locket"
                    enableVibration(true)
                }
            )
        }

        fun schedule(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, FriendRequestPushJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            scheduler.enqueue(info, JobWorkItem(Intent()))
        }

        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        }

        fun clear(context: Context, owner: String, uid: String) {
            context.getSystemService(NotificationManager::class.java)?.cancel(tag(owner, uid), NOTIFICATION_ID)
        }

        private fun notify(context: Context, manager: NotificationManager, owner: String, request: FriendRequest) {
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED) return
            if (!manager.areNotificationsEnabled()) return
            createChannel(context)
            val name = request.displayName.takeIf { it.isNotBlank() && it != request.uid }
                ?: request.username.takeIf { it.isNotBlank() }
            val intent = Intent(context, MainActivity::class.java)
                .putExtra("open_friends", true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pending = PendingIntent.getActivity(context, 41205, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notification = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_more)
                .setContentTitle("Lời mời kết bạn")
                .setContentText(name?.let { "$it đã gửi lời mời kết bạn" } ?: "Bạn có lời mời kết bạn mới")
                .setContentIntent(pending)
                .setCategory(NotificationCompat.CATEGORY_SOCIAL)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build()
            try { manager.notify(tag(owner, request.uid), NOTIFICATION_ID, notification) }
            catch (_: SecurityException) { }
        }
    }
}
