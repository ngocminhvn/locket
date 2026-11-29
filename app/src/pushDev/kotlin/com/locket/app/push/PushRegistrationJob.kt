package com.locket.app.push

import android.app.job.JobParameters
import android.app.job.JobService
import android.util.Log
import com.google.android.gms.tasks.Task
import com.locket.app.LocketApplication
import com.locket.app.api.LocketApiClient
import kotlinx.coroutines.*
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import java.security.MessageDigest

internal class PushRegistrationJob : JobService() {
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running?.cancel()
        running = CoroutineScope(Dispatchers.Main).launch {
            try {
                withTimeout(45_000L) { register() }
            } catch (_: TimeoutCancellationException) {
                Log.w(PushBridge.TAG, "Registration timed out")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Log.w(PushBridge.TAG, "Registration failed; retry on next app entry")
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return false
    }

    override fun onDestroy() {
        running?.cancel()
        super.onDestroy()
    }

    private suspend fun register() {
        val app = application as LocketApplication
        val session = app.sessionManager
        val owner = session.currentUser.uid
        fun active() = session.isLoggedIn && owner.isNotBlank() && session.currentUser.uid == owner
        if (!active()) return
        val messaging = PushBridge.messaging(app) ?: return
        val token = messaging.token.awaitValue()
        if (!active()) return
        Log.i(PushBridge.TAG, "FCM token obtained")
        val installation = PushBridge.installationId(app)
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest((installation + ":" + token).toByteArray()).joinToString("") { "%02x".format(it) }
        if (session.readAux(owner, PushBridge.ACK) == fingerprint) return
        val api = LocketApiClient(
            getToken = { session.idToken.takeIf { active() } },
            getUid = { owner.takeIf { active() } },
            getRefreshToken = { session.refreshToken.takeIf { active() } },
            isTokenStale = { session.isTokenStale },
            tokenRefreshLock = session.tokenRefreshLock,
            replaceTokens = session::replaceTokens
        )
        val result = api.registerNotificationToken(owner, token, installation)
        if (!active()) return
        if (result.isSuccess) {
            session.writeAux(owner, PushBridge.ACK, fingerprint)
            Log.i(PushBridge.TAG, "Server acknowledged token; delivery not yet verified")
        } else {
            Log.w(PushBridge.TAG, "Server rejected token or acknowledgement unverified")
        }
    }

    private suspend fun <T> Task<T>.awaitValue(): T = suspendCancellableCoroutine { continuation ->
        addOnCompleteListener { task ->
            if (!continuation.isActive) return@addOnCompleteListener
            if (task.isSuccessful) continuation.resume(task.result)
            else continuation.resumeWithException(task.exception ?: IllegalStateException("FCM task failed"))
        }
    }
}
