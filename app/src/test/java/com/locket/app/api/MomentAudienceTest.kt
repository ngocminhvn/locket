package com.locket.app.api

import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

class MomentAudienceTest {
    @Test fun privateAudienceSendsEmptyRecipientsAndFlag() {
        val payload = JsonObject()
        MomentAudience.write(payload, "self", emptyList(), true)
        assertTrue(payload.get("sent_to_self_only").asBoolean)
        assertTrue(payload.getAsJsonArray("recipients").size() == 0)
    }

    @Test fun normalAudienceHasNoPrivateFlag() {
        for (recipients in listOf(emptyList(), listOf("friend"))) {
            val payload = JsonObject()
            MomentAudience.write(payload, "self", recipients, false)
            assertFalse(payload.has("sent_to_self_only"))
            assertEquals(recipients, payload.getAsJsonArray("recipients").map { it.asString })
        }
    }

    @Test fun groupAudienceUsesDedicatedGroupObject() {
        val payload = JsonObject()
        MomentAudience.write(payload, "self", emptyList(), false, "group-id")
        assertEquals("group-id", payload.getAsJsonObject("group").get("id").asString)
        assertEquals("", payload.getAsJsonObject("group").get("message_client_token").asString)
        assertEquals(0, payload.getAsJsonArray("recipients").size())
        assertFalse(payload.has("sent_to_self_only"))
        assertTrue(runCatching { MomentAudience.validate("self", listOf("friend"), false, "group-id") }.isFailure)
        assertTrue(runCatching { MomentAudience.validate("self", emptyList(), true, "group-id") }.isFailure)
        assertTrue(runCatching { MomentAudience.validate("self", emptyList(), false, "") }.isFailure)
    }

    @Test fun rejectsNonemptyPrivateRecipients() {
        for (recipients in listOf(listOf("self"), listOf("friend"), listOf("self", "friend"))) {
            assertTrue(runCatching { MomentAudience.write(JsonObject(), "self", recipients, true) }.isFailure)
        }
        assertTrue(runCatching { MomentAudience.validate("self", listOf("self"), false) }.isFailure)
    }
}
