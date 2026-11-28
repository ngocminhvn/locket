package com.locket.app.storage.db

import com.locket.app.model.ChatMessage
import com.locket.app.model.Conversation
import com.locket.app.model.Friend
import com.locket.app.model.Moment
import com.locket.app.storage.SessionManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Lop cache that duy nhat cua app (Room/SQLite).
 *
 * - Nguon hien thi chinh: UI doc Flow tu Room -> mo app la thay du lieu
 *   cache ngay, khong cho mang. Sync chay nen, xong moi ghi de Room.
 * - Chi luu ban sao du lieu that da lay tu API. Khong sinh du lieu gia.
 * - Keep one widget moment in preferences for widget updates. Full moment
 *   history is stored in Room.
 * - Token/email/savedEmail van o SessionManager, khong chuyen sang Room.
 */
class LocketCache(
    private val db: LocketDatabase,
    private val sessionManager: SessionManager
) {
    private val dao: LocketDao get() = db.dao()

    /** Paint the newest cached page first, then hydrate the remaining ordered history. */
    internal suspend fun readCachedMoments(onFirstPage: (List<Moment>) -> Unit): List<Moment> {
        val pageSize = 100
        var page = dao.newestMoments(pageSize)
        val first = withContext(Dispatchers.Default) { page.map { it.toModel() } }
        onFirstPage(first)
        if (page.size < pageSize) return first
        val all = ArrayList(first)
        while (page.size == pageSize) {
            val oldest = page.last()
            page = dao.olderMoments(oldest.timestampSeconds, oldest.id, pageSize)
            all.addAll(withContext(Dispatchers.Default) { page.map { it.toModel() } })
        }
        return all
    }

    suspend fun latestMomentByFriend(uid: String): Moment? = dao.latestMomentByFriend(uid)?.toModel()

    fun observeFriends(): Flow<List<Friend>> =
        dao.observeFriends().map { list -> list.map { it.toModel() } }

    fun observeConversations(): Flow<List<Conversation>> =
        dao.observeConversations().map { list -> list.map { it.toModel() } }

    internal data class ChatCursor(val time: Long, val id: String)
    internal data class ChatWindow(val first: ChatCursor, val hasOlder: Boolean)

    internal suspend fun chatWindow(conversationId: String, before: ChatCursor? = null): ChatWindow? {
        val size = 100
        val rows = if (before == null) dao.newestChatMessages(conversationId, size + 1)
        else dao.olderChatMessages(conversationId, before.time, before.id, size + 1)
        val oldest = rows.getOrNull(minOf(size, rows.size) - 1) ?: return null
        // Keep a lower bound so new messages never shift older visible rows out.
        return ChatWindow(ChatCursor(oldest.createdAtMs, oldest.id), rows.size > size)
    }

    internal fun observeChatMessages(conversationId: String, cursor: ChatCursor): Flow<List<ChatMessage>> = flow {
        var mapped = emptyMap<String, Pair<ChatMessageEntity, ChatMessage>>()
        dao.observeChatMessagesFrom(conversationId, cursor.time, cursor.id).distinctUntilChanged().collect { rows ->
            val messages = withContext(Dispatchers.Default) {
                val next = HashMap<String, Pair<ChatMessageEntity, ChatMessage>>(rows.size)
                rows.map { entity ->
                    val previous = mapped[entity.id]
                    val entry = if (previous?.first == entity) previous else entity to entity.toModel()
                    next[entity.id] = entry
                    entry.second
                }.also { mapped = next }
            }
            emit(messages)
        }
    }

    internal suspend fun applyChatChanges(account: String, conversationId: String, messages: List<ChatMessage>, deleted: Set<String> = emptySet()) {
        val entities = withContext(Dispatchers.Default) { messages.map { it.toEntity() } }
        if (isActive(account) && (entities.isNotEmpty() || deleted.isNotEmpty())) {
            dao.applyChatChanges(conversationId, entities, deleted)
        }
    }

    internal suspend fun insertOlderChatMessages(account: String, messages: List<ChatMessage>) {
        val entities = withContext(Dispatchers.Default) { messages.map { it.toEntity() } }
        if (isActive(account) && entities.isNotEmpty()) dao.insertOlderChatMessages(entities)
    }

    internal suspend fun applyMomentChanges(
        account: String,
        upserts: List<Moment>,
        deleted: Set<String>,
        newest: Moment?,
        widgetChanged: Boolean
    ) {
        val entities = withContext(Dispatchers.Default) { upserts.map { it.toEntity() } }
        if (!isActive(account)) return
        if (entities.isNotEmpty() || deleted.isNotEmpty()) dao.applyMomentDelta(entities, deleted)
        if (widgetChanged && isActive(account)) sessionManager.saveWidgetMoment(account, newest)
    }

    private fun isActive(account: String): Boolean =
        !sessionManager.roomCacheClearPending && sessionManager.isLoggedIn && sessionManager.currentUser.uid == account

    suspend fun saveMomentChanges(account: String, before: List<Moment>, after: List<Moment>, tombstones: Set<String>) {
        val delta = withContext(Dispatchers.Default) {
            val old = before.associateByTo(HashMap()) { it.id }
            val deleted = HashSet(tombstones)
            val upserts = after.mapNotNull { next ->
                val previous = old.remove(next.id)
                if (previous != next) next.toEntity() else null
            }
            deleted.addAll(old.keys)
            upserts to deleted
        }
        if (!isActive(account)) return
        if (delta.first.isNotEmpty() || delta.second.isNotEmpty()) dao.applyMomentDelta(delta.first, delta.second)
        if (isActive(account) && (before.firstOrNull() != after.firstOrNull() || !sessionManager.hasWidgetMoment(account))) {
            sessionManager.saveWidgetMoment(account, after.firstOrNull())
        }
    }

    suspend fun saveFriends(friends: List<Friend>) {
        dao.reconcileFriends(friends.map { it.toEntity() })
        withContext(Dispatchers.IO) { sessionManager.saveFriends(friends) }
    }

    suspend fun saveConversations(conversations: List<Conversation>) {
        // Sua hang UID cu: neu displayName dang la UID nhung bang friends
        // co ten that thi thay bang ten that — khong de hang UID nam lai
        // trong cache roi hien ra du sync moi da resolve duoc.
        val repaired = conversations.map { c ->
            if (c.friend.displayName.isBlank() || c.friend.displayName == c.friend.uid) {
                val cached = dao.getFriend(c.friend.uid)?.toModel()
                if (cached != null && cached.displayName.isNotBlank() && cached.displayName != cached.uid) {
                    c.copy(
                        friend = c.friend.copy(
                            displayName = cached.displayName,
                            username = cached.username.ifBlank { c.friend.username },
                            avatarUrl = cached.avatarUrl.ifBlank { c.friend.avatarUrl }
                        )
                    )
                } else c
            } else c
        }
        dao.reconcileConversations(repaired.map { it.toEntity() })
    }

    suspend fun clearAll() {
        dao.clearAll()
        sessionManager.roomCacheClearPending = false
    }

    /**
     * Migrate 1 lan duy nhat: chuyen cache JSON cu trong SharedPreferences
     * (cached_moments / cached_friends) sang Room. Chi chay khi Room con
     * trong; xong danh dau bang co room_cache_migrated_v1 trong prefs.
     * Khong xoa JSON cu — de lam fallback, widget van dung no.
     */
    suspend fun migrateLegacyCacheIfNeeded() {
        if (sessionManager.roomCacheMigrated) return
        if (dao.momentCount() == 0) {
            val legacy = sessionManager.getSavedMoments()
            if (legacy.isNotEmpty()) {
                dao.replaceMoments(legacy.map { it.toEntity() })
            }
        }
        if (dao.friendCount() == 0) {
            val legacy = sessionManager.getFriends()
            if (legacy.isNotEmpty()) {
                dao.replaceFriends(legacy.map { it.toEntity() })
            }
        }
        sessionManager.roomCacheMigrated = true
    }
}
