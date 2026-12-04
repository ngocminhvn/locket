package com.locket.app.push

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.locket.app.LocketApplication
import com.locket.app.widget.WidgetRefreshJob

/**
 * FCM is a signal only. Chat content and widget images are always fetched from
 * the authenticated Locket API; the payload never becomes authoritative data.
 *
 * The original Locket sender is only reachable when this build uses the
 * original Firebase project (and the original package/certificate identity).
 * The private-project widget topic mode still works unchanged.
 */
class LocketPushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        Log.i(PushBridge.TAG, "FCM token refresh callback")
        PushBridge.reconcileWidgetTopic(applicationContext, tokenChanged = true)
        PushBridge.schedule(applicationContext)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val app = application as LocketApplication
        val session = app.sessionManager
        if (!session.isLoggedIn || session.currentUser.uid.isBlank()) {
            Log.i(PushBridge.TAG, "FCM ignored: no active session")
            return
        }
        if (PushBridge.loggingOut) {
            Log.i(PushBridge.TAG, "FCM ignored: logout in progress")
            return
        }
        val data = message.data
        val type = data["type"]
        val route = PushRoute.parse(type, data["conversationId"], data["moment"], data["groupId"])
        // Never log payload, sender, tokens or raw IDs; only allowlisted types.
        Log.i(PushBridge.TAG, "FCM received; type=${route?.type ?: type ?: "unknown"}; notification=${message.notification != null}; priority=${message.priority}; originalPriority=${message.originalPriority}")

        if (route?.type == "chat-message") {
            val conversationId = route.target
            if (conversationId.isNullOrBlank()) {
                Log.w(PushBridge.TAG, "Chat push without conversationId")
                return
            }
            // Realtime only runs while the app is foreground. A background chat
            // signal becomes a notification backed by a fresh API read. Post a
            // provisional alert immediately so a slow or failed API read cannot
            // swallow the notification; the job replaces it with real content.
            if (!isAppInForeground(app)) {
                val notification = message.notification
                app.notifyChatMessage(conversationId, notification?.title, notification?.body)
            }
            ChatNotificationJob.schedule(app, conversationId)
            Log.i(PushBridge.TAG, "Chat notification job enqueued")
            return
        }
        if (route?.type == "friend-request") {
            FriendRequestPushJob.schedule(app)
            Log.i(PushBridge.TAG, "Friend request refresh enqueued")
            return
        }
        // Moment pushes are the widget trigger, including data-only pushes and
        // group moments that PushRoute deliberately does not route to a screen.
        if (type == "moment" || type == "moment-reaction") {
            WidgetRefreshJob.schedule(app, immediate = true, automatic = true)
            Log.i(PushBridge.TAG, "Widget refresh enqueued from moment push")
            val notification = message.notification
            if (notification != null && route != null) {
                postMomentNotification(app, route, notification, message.messageId)
            }
            return
        }
        // Group chat is notification-only in the original client and never
        // touches the widget. This build has no group notification worker, so
        // ignore the signal rather than refreshing the widget on a chat message.
        if (type in GROUP_CHAT_TYPES) return
        // Unknown data-only messages are treated as a silent widget invalidation,
        // matching the original client's "data-only message received" path.
        if (message.notification == null) {
            WidgetRefreshJob.schedule(app, immediate = true, automatic = true)
        }
    }

    private fun postMomentNotification(
        app: LocketApplication,
        route: PushRoute,
        notification: RemoteMessage.Notification,
        messageId: String?
    ) {
        val manager = app.getSystemService(android.app.NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(app, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val intent = android.content.Intent(app, com.locket.app.MainActivity::class.java)
            .putExtra("type", route.type).putExtra("moment", route.target)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val id = messageId?.hashCode() ?: System.nanoTime().hashCode()
        val pending = android.app.PendingIntent.getActivity(app, id, intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val title = notification.title ?: return
        val builder = androidx.core.app.NotificationCompat.Builder(app, "high-priority")
            .setSmallIcon(android.R.drawable.stat_notify_more).setContentTitle(title)
            .setContentText(notification.body).setAutoCancel(true).setContentIntent(pending)
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
        try { manager.notify("fcm-moment", id, builder.build()) } catch (_: SecurityException) { }
    }

    private companion object {
        val GROUP_CHAT_TYPES = setOf(
            "group-chat-message", "group-chat-reaction",
            "group-user-added", "group-user-removed"
        )
    }

    override fun onDeletedMessages() {
        val app = application as LocketApplication
        if (app.sessionManager.isLoggedIn && !PushBridge.loggingOut) {
            Log.i(PushBridge.TAG, "FCM deleted messages; reconcile inbox and eligible widget")
            WidgetRefreshJob.schedule(app, immediate = true, automatic = true)
            FriendRequestPushJob.schedule(app)
        }
    }
}
