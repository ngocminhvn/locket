package com.locket.app.api

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import com.locket.app.api.DeleteConfirmation.Policy

class DeleteConfirmationTest {
    private fun confirms(json: String, policy: Policy = Policy.MOMENT_UID) =
        DeleteConfirmation.confirms(JsonParser.parseString(json), "target-id", policy)

    @Test fun momentRequiresExactDeletedUid() {
        assertTrue(confirms("""{"result":{"data":["target-id"]}}"""))
        assertTrue(confirms("""{"data":["target-id"]}"""))
        assertFalse(confirms("""{"result":{"data":[]}}"""))
        assertFalse(confirms("""{"result":{"status":200,"data":["other-id"]}}"""))
        assertFalse(confirms("""{"result":{"data":["target-id"],"errors":["rejected"]}}"""))
        assertFalse(confirms("""{"result":{"data":["target-id"],"success":false}}"""))
        assertFalse(confirms("""{"result":{"status":200}}"""))
    }

    @Test fun chatDeletionRequiresStatus200ButDoesNotInterpretData() {
        assertTrue(confirms("""{"result":{"status":200,"data":[]}}""", Policy.STATUS_200))
        assertTrue(confirms("""{"result":{"status":200,"data":["other-id"]}}""", Policy.STATUS_200))
        assertTrue(confirms("""{"result":{"status":200,"data":[{"other":"payload"}]}}""", Policy.STATUS_200))
        assertFalse(confirms("""{"result":{"status":201}}""", Policy.STATUS_200))
        assertFalse(confirms("""{"result":{"data":["target-id"]}}""", Policy.STATUS_200))
    }

    @Test fun unverifiedEndpointsPreservePreviousStatusRule() {
        assertTrue(confirms("""{"result":{"status":204,"data":[]}}""", Policy.STATUS_2XX))
        assertTrue(confirms("""{"result":{"status":200,"data":["other-id"]}}""", Policy.STATUS_2XX))
        assertFalse(confirms("""{"result":{"data":["target-id"]}}""", Policy.STATUS_2XX))
        assertFalse(confirms("""{"result":{"status":200,"errors":["failed"]}}""", Policy.STATUS_2XX))
    }

    @Test fun removeFriendUsesErrorContractNotUidArray() {
        assertTrue(confirms("""{"result":{"data":[]}}""", Policy.REMOVE_FRIEND))
        assertTrue(confirms("""{"result":{"data":["other-id"]}}""", Policy.REMOVE_FRIEND))
        assertTrue(confirms("""{"result":{"status":200}}""", Policy.REMOVE_FRIEND))
        assertFalse(confirms("""{"result":{"status":401}}""", Policy.REMOVE_FRIEND))
        assertFalse(confirms("""{"result":{"errors":["failed"]}}""", Policy.REMOVE_FRIEND))
        assertFalse(confirms("""{"result":{"success":false}}""", Policy.REMOVE_FRIEND))
        assertFalse(confirms("""{"error":{"message":"failed"}}""", Policy.REMOVE_FRIEND))
        assertFalse(confirms("""{}""", Policy.REMOVE_FRIEND))
    }
}
