package com.locket.app.push

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.locket.app.LocketApplication
import com.locket.app.widget.WidgetRefreshJob

/** Treat push only as an invalidation signal, never as authoritative feed content. */
class LocketPushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        Log.i(PushBridge.TAG, "FCM token refresh callback")
        PushBridge.reconcileWidgetTopic(applicationContext, tokenChanged = true)
        PushBridge.schedule(applicationContext)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val app = application as LocketApplication
        val session = app.sessionManager
        if (!session.isLoggedIn || session.currentUser.uid.isBlank()) return
        if (PushBridge.loggingOut) return
        if (message.data["type"] == PushBridge.WIDGET_TOPIC) {
            if (PushBridge.isWidgetCronConfigured(app) &&
                message.from == "/topics/${PushBridge.WIDGET_TOPIC}" && message.notification == null) {
                Log.i(PushBridge.TAG, "FCM widget cron received")
                WidgetRefreshJob.schedule(app, immediate = true, automatic = true)
            }
            return
        }
        val route = PushRoute.parse(message.data["type"], message.data["conversationId"], message.data["moment"], message.data["groupId"])
        // Never log payload, sender, tokens or raw IDs; only allowlisted types.
        Log.i(PushBridge.TAG, "FCM received; type=${route?.type ?: "unknown"}; notification=${message.notification != null}; priority=${message.priority}; originalPriority=${message.originalPriority}")
        if (route?.type == "friend-request") {
            FriendRequestPushJob.schedule(app)
            Log.i(PushBridge.TAG, "Friend request refresh enqueued")
        }
        // When FCM delivers a notification message to the service in foreground,
        // Android does not auto-render it. Leave chat to the existing realtime
        // notifier and friend requests to the authenticated inbox job.
        if (route?.type in setOf("moment", "moment-reaction")) {
            val notification = message.notification ?: return
            val manager = app.getSystemService(android.app.NotificationManager::class.java) ?: return
            if (!manager.areNotificationsEnabled()) return
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) return
            val intent = android.content.Intent(app, com.locket.app.MainActivity::class.java)
                .putExtra("type", route?.type).putExtra("moment", route?.target)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val id = message.messageId?.hashCode() ?: System.nanoTime().hashCode()
            val pending = android.app.PendingIntent.getActivity(app, id, intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
            val title = notification.title ?: return
            val builder = androidx.core.app.NotificationCompat.Builder(app, "high-priority")
                .setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle(title)
                .setContentText(notification.body).setAutoCancel(true).setContentIntent(pending)
                .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
            try { manager.notify("fcm-moment", id, builder.build()) } catch (_: SecurityException) { }
        }
    }

    override fun onDeletedMessages() {
        val app = application as LocketApplication
        if (app.sessionManager.isLoggedIn && !PushBridge.loggingOut) {
            Log.i(PushBridge.TAG, "FCM deleted messages; reconcile inbox and eligible widget")
            if (PushBridge.isWidgetCronConfigured(app)) {
                WidgetRefreshJob.schedule(app, immediate = true, automatic = true)
            }
            FriendRequestPushJob.schedule(app)
        }
    }
}
