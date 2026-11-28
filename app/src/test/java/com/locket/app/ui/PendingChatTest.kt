package com.locket.app.ui

import com.locket.app.model.ChatMessage
import org.junit.Assert.*
import org.junit.Test

class PendingChatTest {
    @Test
    fun sameTextCanBeSentTwiceAndIncomingEchoCannotConfirm() {
        val first = LocketViewModel.PendingChat("one", "friend", "same", 1L)
        val second = first.copy(token = "two", failed = true)
        val otherChat = first.copy(receiver = "other")
        val pending = listOf(first, second, otherChat)
        val confirmed = ChatMessage("server", "conversation", "self", true, "same", 10L, first.token)
        val incoming = confirmed.copy(id = "incoming", isMe = false, clientToken = second.token)
        assertSame(pending, reconcilePendingChat(pending, "friend", listOf(incoming)))
        assertEquals(listOf(second, otherChat), reconcilePendingChat(pending, "friend", listOf(incoming, confirmed)))
        assertEquals(listOf(otherChat), reconcilePendingChat(listOf(second, otherChat), "friend", listOf(confirmed.copy(clientToken = second.token))))
    }
}
