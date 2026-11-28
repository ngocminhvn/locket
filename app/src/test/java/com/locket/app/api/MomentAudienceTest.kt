package com.locket.app.api

import com.google.gson.JsonObject
import org.junit.Assert.*
import org.junit.Test

class MomentAudienceTest {
    @Test fun privateAudienceSendsOnlyOwnerAndFlag() {
        val payload = JsonObject()
        MomentAudience.write(payload, "self", listOf("self"), true)
        assertTrue(payload.get("sent_to_self_only").asBoolean)
        assertEquals(listOf("self"), payload.getAsJsonArray("recipients").map { it.asString })
    }

    @Test fun normalAudienceHasNoPrivateFlag() {
        for (recipients in listOf(emptyList(), listOf("friend"))) {
            val payload = JsonObject()
            MomentAudience.write(payload, "self", recipients, false)
            assertFalse(payload.has("sent_to_self_only"))
            assertEquals(recipients, payload.getAsJsonArray("recipients").map { it.asString })
        }
    }

    @Test fun rejectsPrivateBroadcastOrMixedRecipients() {
        for (recipients in listOf(emptyList(), listOf("friend"), listOf("self", "friend"))) {
            assertTrue(runCatching { MomentAudience.write(JsonObject(), "self", recipients, true) }.isFailure)
        }
        assertTrue(runCatching { MomentAudience.validate("self", listOf("self"), false) }.isFailure)
    }
}
