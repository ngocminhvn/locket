package com.locket.app.push

/** Android notification type/field names verified in original NotificationProvider.
 * Unknown types must never invent a destination or trigger an inbox read. */
internal data class PushRoute(val type: String, val target: String? = null) {
    companion object {
        fun parse(type: String?, conversationId: String?, moment: String?, groupId: String?): PushRoute? =
            when (type) {
                "friend-request" -> PushRoute(type)
                "chat-message" -> PushRoute(type, conversationId?.takeIf { it.isNotBlank() })
                "moment" -> if (!groupId.isNullOrBlank()) PushRoute("group-moment", groupId)
                    else PushRoute(type, moment?.takeIf { it.isNotBlank() })
                "moment-reaction" -> if (!groupId.isNullOrBlank()) PushRoute("group-moment", groupId)
                    else PushRoute(type, moment?.takeIf { it.isNotBlank() })
                "group-chat-message", "group-chat-reaction", "group-user-added", "group-user-removed" ->
                    PushRoute(type, groupId?.takeIf { it.isNotBlank() })
                "rollcall-post", "rollcall-prompt", "rollcall-comment", "rollcall-comment-like", "rollcall-reaction",
                "monthly-rewind", "upload-failure", "paywall", "rewarded-referral" -> PushRoute(type)
                else -> null
            }
    }
}
