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

    @Test fun rejectsNonemptyPrivateRecipients() {
        for (recipients in listOf(listOf("self"), listOf("friend"), listOf("self", "friend"))) {
            assertTrue(runCatching { MomentAudience.write(JsonObject(), "self", recipients, true) }.isFailure)
        }
        assertTrue(runCatching { MomentAudience.validate("self", listOf("self"), false) }.isFailure)
    }
}
