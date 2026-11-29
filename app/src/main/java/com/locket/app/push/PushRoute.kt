package com.locket.app.push

/** Android notification type/field names verified in original NotificationProvider.
 * Unknown types must never invent a destination or trigger an inbox read. */
internal data class PushRoute(val type: String, val target: String? = null) {
    companion object {
        fun parse(type: String?, conversationId: String?, moment: String?, groupId: String?): PushRoute? =
            when (type) {
                "friend-request" -> PushRoute(type)
                "chat-message" -> PushRoute(type, conversationId?.takeIf { it.isNotBlank() })
                "moment", "moment-reaction" -> if (!groupId.isNullOrBlank()) null
                    else PushRoute(type, moment?.takeIf { it.isNotBlank() })
                else -> null
            }
    }
}
