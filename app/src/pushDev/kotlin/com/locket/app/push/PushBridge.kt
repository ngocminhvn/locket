package com.locket.app.push

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.locket.app.LocketApplication
import com.locket.app.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import com.locket.app.api.LocketApiClient
import com.google.firebase.installations.FirebaseInstallations
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Experimental, enabled for configured builds. No periodic registration job. */
internal object PushBridge {
    const val TAG = "LocketPush"
    private const val JOB_ID = 41204
    internal const val ACK = "push_registration_ack"
    internal const val REGISTERED_FID = "push_registered_fid"
    @Volatile internal var loggingOut = false
        private set
    internal val registrationLock = kotlinx.coroutines.sync.Mutex()

    internal fun messaging(context: Context): FirebaseMessaging? {
        if (FirebaseApp.getApps(context).isEmpty()) return null
        return runCatching { FirebaseMessaging.getInstance() }.getOrNull()
    }

    fun schedule(context: Context) {
        val app = context.applicationContext as LocketApplication
        if (loggingOut || !app.sessionManager.isLoggedIn || app.sessionManager.currentUser.uid.isBlank()) return
        if (messaging(app) == null) {
            Log.i(TAG, "FCM not configured")
            return
        }
        val scheduler = app.getSystemService(JobScheduler::class.java) ?: return
        if (scheduler.getPendingJob(JOB_ID) != null) return
        val result = scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(app, PushRegistrationJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
        if (result != JobScheduler.RESULT_SUCCESS) Log.w(TAG, "Registration job not scheduled")
    }

    suspend fun beforeLogout(context: Context) {
        loggingOut = true
        if (BuildConfig.FCM_DIAGNOSTIC) {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
            FriendRequestPushJob.cancel(context)
            Log.i(TAG, "DIAG logout; push registration left unchanged")
            return
        }
        try {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
            FriendRequestPushJob.cancel(context)
            val app = context.applicationContext as LocketApplication
            val session = app.sessionManager
            val owner = session.currentUser.uid
            fun active() = session.isLoggedIn && owner.isNotBlank() && session.currentUser.uid == owner
            if (messaging(context) == null) return
            // Original Android clears the server registration with JSON null, bounded to 3 seconds.
            val cleared = withTimeoutOrNull(3_000L) {
                registrationLock.withLock {
                    if (!active()) return@withLock false
                    val fid = session.readAux(owner, REGISTERED_FID) ?: suspendCancellableCoroutine<String> { continuation ->
                        FirebaseInstallations.getInstance().id.addOnCompleteListener { task ->
                            if (continuation.isActive) {
                                if (task.isSuccessful) continuation.resume(task.result)
                                else continuation.resumeWithException(IllegalStateException("FID unavailable"))
                            }
                        }
                    }
                    val api = LocketApiClient(
                        getToken = { session.idToken.takeIf { active() } },
                        getUid = { owner.takeIf { active() } },
                        getRefreshToken = { session.refreshToken.takeIf { active() } },
                        isTokenStale = { session.isTokenStale },
                        tokenRefreshLock = session.tokenRefreshLock,
                        replaceTokens = session::replaceTokens
                    )
                    api.registerNotificationToken(owner, null, fid).isSuccess
                }
            }
            Log.i(TAG, if (cleared == true) "Server token clear acknowledged" else "Server token clear unconfirmed")
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { Log.w(TAG, "Server token clear failed") }
        finally {
            val app = context.applicationContext as LocketApplication
            app.sessionManager.writeAux(app.sessionManager.currentUser.uid, ACK, null)
            runCatching {
                messaging(context)?.let { fcm ->
                    fcm.isAutoInitEnabled = false
                    fcm.deleteToken().addOnCompleteListener { task ->
                        Log.i(TAG, if (task.isSuccessful) "Local token revoked" else "Local token revocation failed")
                    }
                }
            }.onFailure { Log.w(TAG, "Local token revocation could not start") }
        }
    }

    fun afterLogout() { loggingOut = false }
}
