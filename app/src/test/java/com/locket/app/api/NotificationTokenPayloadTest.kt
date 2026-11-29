package com.locket.app.api

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class NotificationTokenPayloadTest {
    @Test fun registerUsesGivenInstallationAndToken() {
        val data = JsonParser.parseString(notificationTokenPayload("test-token", "test-fid").toString())
            .asJsonObject.getAsJsonObject("data")
        assertEquals("test-token", data.get("notification_token").asString)
        assertEquals("test-fid", data.get("installation_id").asString)
    }

    @Test fun logoutSerializesExplicitNullNotMissingOrStringNull() {
        val data = JsonParser.parseString(notificationTokenPayload(null, "test-fid").toString())
            .asJsonObject.getAsJsonObject("data")
        assertTrue(data.has("notification_token"))
        assertTrue(data.get("notification_token").isJsonNull)
        assertEquals("test-fid", data.get("installation_id").asString)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsEmptyInstallation() {
        notificationTokenPayload(null, "")
    }
}
