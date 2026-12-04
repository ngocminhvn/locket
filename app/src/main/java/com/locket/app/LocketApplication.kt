package com.locket.app

import android.app.Application
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import com.locket.app.storage.SessionManager
import com.locket.app.storage.db.LocketCache
import com.locket.app.storage.db.LocketDatabase

class LocketApplication : Application(), ImageLoaderFactory {
    lateinit var sessionManager: SessionManager
        private set

    internal lateinit var ownAvatarStore: com.locket.app.storage.OwnAvatarStore
        private set

    internal lateinit var avatarProfiles: com.locket.app.storage.AvatarProfiles
        private set

    lateinit var database: LocketDatabase
        private set

    // Cache that Room — nguon hien thi chinh cua app (xem LocketCache).
    lateinit var cache: LocketCache
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        createMessageChannel()
        com.locket.app.push.FriendRequestPushJob.createChannel(this)
        getSystemService(android.app.NotificationManager::class.java)?.createNotificationChannel(
            android.app.NotificationChannel("high-priority", "Thông báo Locket", android.app.NotificationManager.IMPORTANCE_HIGH)
        )
        sessionManager = SessionManager(this)
        avatarProfiles = com.locket.app.storage.AvatarProfiles(sessionManager)
        ownAvatarStore = com.locket.app.storage.OwnAvatarStore(this, sessionManager)
        database = Room.databaseBuilder(this, LocketDatabase::class.java, "locket_cache.db")
            // DB moi lap lan dau (version 1); xoa + tao lai neu schema doi
            // o ban phat trien sau — cache chi la ban sao du lieu API nen
            // xoa khong mat du lieu that (sync lai la co).
            .addMigrations(object : Migration(2, 3) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE conversations ADD COLUMN lastMessageAtMs INTEGER")
                }
            })
            .addMigrations(object : Migration(3, 4) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE moments ADD COLUMN overlaysJson TEXT NOT NULL DEFAULT '[]'")
                }
            })
            .addMigrations(object : Migration(4, 5) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE INDEX index_moments_timestampSeconds_id ON moments(timestampSeconds, id)")
                    db.execSQL("CREATE INDEX index_moments_userUid_timestampSeconds_id ON moments(userUid, timestampSeconds, id)")
                    db.execSQL("CREATE INDEX index_chat_messages_conversationId_createdAtMs_id ON chat_messages(conversationId, createdAtMs, id)")
                }
            })
            .addMigrations(object : Migration(5, 6) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE IF NOT EXISTS rewind_picks (owner TEXT NOT NULL, eventKey TEXT NOT NULL, id TEXT NOT NULL, senderUid TEXT NOT NULL, thumbnailUrl TEXT NOT NULL, videoUrl TEXT, caption TEXT NOT NULL, timestampSeconds INTEGER NOT NULL, overlaysJson TEXT NOT NULL, PRIMARY KEY(owner, eventKey, id))")
                }
            })
            .fallbackToDestructiveMigration()
            .build()
        cache = LocketCache(database, sessionManager)
        val widgetManager = android.appwidget.AppWidgetManager.getInstance(this)
        if (widgetManager.getAppWidgetIds(android.content.ComponentName(this,
                com.locket.app.widget.LocketWidgetProvider::class.java)).isNotEmpty()) {
            com.locket.app.widget.WidgetRefreshJob.schedule(this)
        }
    }

    /**
     * Coil dung chung 1 ImageLoader cho ca app (ke ca widget) voi disk
     * cache ro rang 250 MB. Header behavior follows Coil 2 defaults;
     * cache-control and token rotation have not been measured on device.
     */
    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components { add(com.locket.app.storage.AvatarImages.SingleFlight(avatarProfiles)) }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("coil"))
                    .maxSizeBytes(250L * 1024 * 1024)
                    .build()
            }
            .build()
    }

    private fun createMessageChannel() {
        val manager = getSystemService(android.app.NotificationManager::class.java) ?: return
        manager.createNotificationChannel(android.app.NotificationChannel(
            MESSAGE_CHANNEL, "Tin nhắn", android.app.NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Thông báo tin nhắn Locket mới"
            enableVibration(true)
        })
    }

    fun notifyNewMessage(conversation: com.locket.app.model.Conversation, openConversation: Boolean = false) {
        val name = conversation.friend.displayName.takeIf { it.isNotBlank() && it != conversation.friend.uid }
        notifyChatMessage(
            conversation.id,
            name ?: "Locket",
            conversation.lastMessage.ifBlank { "Tin nhắn mới" },
            openConversation
        )
    }

    /**
     * Posts a chat notification keyed by conversation. The FCM service uses
     * this as a provisional alert as soon as a data-only chat push arrives, so
     * the user is notified even if the follow-up API read is slow or fails.
     * The background job replaces it with the fetched conversation content.
     */
    fun notifyChatMessage(
        conversationId: String,
        title: String?,
        text: String?,
        openConversation: Boolean = true
    ) {
        if (conversationId.isBlank() || !sessionManager.isLoggedIn) {
            android.util.Log.i("LocketPush", "Chat notification skipped: no active session")
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED) {
            android.util.Log.i("LocketPush", "Chat notification skipped: POST_NOTIFICATIONS denied")
            return
        }
        val manager = getSystemService(android.app.NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) {
            android.util.Log.i("LocketPush", "Chat notification skipped: notifications disabled")
            return
        }
        val launch = android.content.Intent(this, MainActivity::class.java)
            .putExtra("open_chat", true)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (openConversation) {
            launch.putExtra("type", "chat-message").putExtra("conversationId", conversationId)
        }
        // Per-conversation request code keeps each notification's deep link
        // intact instead of letting FLAG_UPDATE_CURRENT overwrite them all.
        val requestCode = if (openConversation) conversationId.hashCode() else 0
        val pending = android.app.PendingIntent.getActivity(this, requestCode, launch,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val notification = androidx.core.app.NotificationCompat.Builder(this, MESSAGE_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle(title?.takeIf { it.isNotBlank() } ?: "Locket")
            .setContentText(text?.takeIf { it.isNotBlank() } ?: "Tin nhắn mới")
            .setContentIntent(pending)
            .setCategory(androidx.core.app.NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setVisibility(androidx.core.app.NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify("chat:" + conversationId, 1, notification)
            android.util.Log.i("LocketPush", "Chat notification posted")
        } catch (_: SecurityException) {
            // Permission may have been revoked since the check.
            android.util.Log.w("LocketPush", "Chat notification blocked by permission")
        }
    }

    /** Removes the provisional FCM alert when the API says it is not a new message. */
    fun cancelChatMessage(conversationId: String) {
        if (conversationId.isBlank()) return
        getSystemService(android.app.NotificationManager::class.java)
            ?.cancel("chat:" + conversationId, 1)
    }

    fun clearMessageNotifications() {
        getSystemService(android.app.NotificationManager::class.java)?.cancelAll()
    }

    companion object {
        private const val MESSAGE_CHANNEL = "chat_messages"

        lateinit var instance: LocketApplication
            private set
    }
}
