package com.locket.app.push

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.locket.app.LocketApplication
import com.locket.app.widget.WidgetRefreshJob

/** Treat push only as an invalidation signal, never as authoritative feed content. */
class LocketPushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        PushBridge.schedule(applicationContext)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val app = application as LocketApplication
        val session = app.sessionManager
        if (!session.isLoggedIn || session.currentUser.uid.isBlank()) return
        Log.i(PushBridge.TAG, "FCM received; enqueue widget refresh")
        WidgetRefreshJob.schedule(app, immediate = true)
    }

    override fun onDeletedMessages() {
        val app = application as LocketApplication
        if (app.sessionManager.isLoggedIn) WidgetRefreshJob.schedule(app, immediate = true)
    }
}
