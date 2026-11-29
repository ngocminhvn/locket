package com.locket.app.api

import com.google.gson.JsonParser
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcceptFriendRequestConfirmationTest {
    private fun confirms(json: String) =
        confirmsAcceptedFriend(JsonParser.parseString(json), "target-id")

    @Test fun acceptsMatchingUidWithoutStatus() {
        assertTrue(confirms("""{"result":{"data":{"user_uid":"target-id"}}}"""))
        assertTrue(confirms("""{"result":{"status":200,"data":{"user_uid":"target-id"}}}"""))
    }

    @Test fun rejectsMissingMismatchedOrMalformedUid() {
        assertFalse(confirms("""{"result":{"status":200}}"""))
        assertFalse(confirms("""{"result":{"data":{"user_uid":"other-id"}}}"""))
        assertFalse(confirms("""{"result":{"data":{"user_uid":null}}}"""))
        assertFalse(confirms("""{"result":{"data":{"user_uid":123}}}"""))
        assertFalse(confirms("""{"result":{"data":["target-id"]}}"""))
        assertFalse(confirms("""{"data":{"user_uid":"target-id"}}"""))
    }

    @Test fun rejectsExplicitServerErrorsEvenWithMatchingUid() {
        assertFalse(confirms("""{"result":{"status":403,"data":{"user_uid":"target-id"}}}"""))
        assertFalse(confirms("""{"result":{"errors":["rejected"],"data":{"user_uid":"target-id"}}}"""))
        assertFalse(confirms("""{"result":{"success":false,"data":{"user_uid":"target-id"}}}"""))
        assertFalse(confirms("""{"error":{"message":"failed"},"result":{"data":{"user_uid":"target-id"}}}"""))
    }
}
