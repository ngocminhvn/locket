package com.locket.app.push

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.locket.app.LocketApplication
import java.util.UUID

/** Experimental, opt-in per configured Dev build. No periodic registration job. */
internal object PushBridge {
    const val TAG = "LocketPush"
    private const val JOB_ID = 41204
    private const val PREFS = "locket_push_installation"
    internal const val ACK = "push_registration_ack"

    internal fun installationId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString("id", null) ?: UUID.randomUUID().toString().also {
            check(prefs.edit().putString("id", it).commit())
        }
    }

    internal fun messaging(context: Context): FirebaseMessaging? {
        if (FirebaseApp.getApps(context).isEmpty()) return null
        return runCatching { FirebaseMessaging.getInstance() }.getOrNull()
    }

    fun schedule(context: Context) {
        val app = context.applicationContext as LocketApplication
        if (!app.sessionManager.isLoggedIn || app.sessionManager.currentUser.uid.isBlank()) return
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

    fun beforeLogout(context: Context) {
        context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
        val app = context.applicationContext as LocketApplication
        app.sessionManager.writeAux(app.sessionManager.currentUser.uid, ACK, null)
        // Revoke the local token, not an unverified server-side sign-out payload.
        val fcm = messaging(context) ?: return
        fcm.isAutoInitEnabled = false
        fcm.deleteToken().addOnCompleteListener { task ->
            Log.i(TAG, if (task.isSuccessful) "Local token revoked" else "Local token revocation failed")
        }
    }
}
