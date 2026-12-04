package com.locket.app.push

import android.app.ActivityManager
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.job.JobWorkItem
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Process
import com.locket.app.LocketApplication
import com.locket.app.api.LocketApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * A background chat push is only an invalidation signal. This job re-reads the
 * conversation from the authenticated API, so the notification never trusts
 * payload text and never marks anything read.
 *
 * Foreground delivery stays with the existing Firestore realtime notifier; the
 * job only posts when the app is not visible to avoid a duplicate system alert.
 */
class ChatNotificationJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = CoroutineScope(Dispatchers.Main).launch {
            var retry = false
            try {
                var work = params.dequeueWork()
                while (work != null) {
                    if (!handle(work.intent.getStringExtra(EXTRA_OWNER),
                            work.intent.getStringExtra(EXTRA_CONVERSATION))) {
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

    private suspend fun handle(expectedOwner: String?, conversationId: String?): Boolean {
        if (conversationId.isNullOrBlank()) return true
        val app = application as LocketApplication
        val session = app.sessionManager
        val owner = session.currentUser.uid
        fun active() = session.isLoggedIn && owner.isNotBlank() && session.currentUser.uid == owner
        if (!active() || owner != expectedOwner) return true
        val api = LocketApiClient(
            getToken = { session.idToken.takeIf { active() } },
            getUid = { owner.takeIf { active() } },
            getRefreshToken = { session.refreshToken.takeIf { active() } },
            isTokenStale = { session.isTokenStale },
            tokenRefreshLock = session.tokenRefreshLock,
            replaceTokens = session::replaceTokens
        )
        if (!api.ensureFreshToken()) return !active()
        val conversations = api.fetchConversations(owner).getOrNull() ?: return !active()
        val conversation = conversations.firstOrNull { it.id == conversationId } ?: return true
        val lastMessageAt = conversation.lastMessageAtMs ?: return true
        val key = "$SEEN_PREFIX$conversationId"
        val previous = session.readAux(owner, key)?.toLongOrNull() ?: 0L
        // Only a newer unread update is worth an alert. Own sends and re-reads
        // never reach this branch.
        if (conversation.unreadCount <= 0 || lastMessageAt <= previous) return true
        if (!active()) return true
        if (!isAppVisible(app)) {
            app.notifyNewMessage(conversation, openConversation = true)
            android.util.Log.i(TAG, "Chat notification posted from background push")
        }
        // Record even while visible: the realtime notifier owns that case, and
        // the same message must not alert again after the app is backgrounded.
        session.writeAux(owner, key, lastMessageAt.toString())
        return true
    }

    private fun isAppVisible(context: Context): Boolean {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return false
        val process = manager.runningAppProcesses?.firstOrNull { it.pid == Process.myPid() } ?: return false
        return process.importance == ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    companion object {
        private const val TAG = "LocketPush"
        private const val JOB_ID = 41206
        private const val EXTRA_OWNER = "owner"
        private const val EXTRA_CONVERSATION = "conversationId"
        private const val SEEN_PREFIX = "chat_notified:"

        fun schedule(context: Context, conversationId: String?) {
            if (conversationId.isNullOrBlank()) return
            val app = context.applicationContext as LocketApplication
            val owner = app.sessionManager.currentUser.uid
            if (!app.sessionManager.isLoggedIn || owner.isBlank()) return
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            val info = JobInfo.Builder(JOB_ID, ComponentName(context, ChatNotificationJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build()
            val result = scheduler.enqueue(info, JobWorkItem(Intent()
                .putExtra(EXTRA_OWNER, owner)
                .putExtra(EXTRA_CONVERSATION, conversationId)))
            if (result != JobScheduler.RESULT_SUCCESS) {
                android.util.Log.w(TAG, "Chat notification job not scheduled")
            }
        }
    }
}
