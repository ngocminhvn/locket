package com.locket.app.api

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class DeleteConfirmationTest {
    private fun confirms(json: String, strict: Boolean = true) =
        DeleteConfirmation.confirms(JsonParser.parseString(json), "moment-under-test", strict)

    @Test fun acceptsObservedResponseShapeAndUnwrappedData() {
        assertTrue(confirms("""{"result":{"data":["moment-under-test"]}}"""))
        assertTrue(confirms("""{"data":["moment-under-test"]}"""))
    }

    @Test fun rejectsEmptyWrongOrConflictingAcknowledgements() {
        assertFalse(confirms("""{"result":{"data":[]}}"""))
        assertFalse(confirms("""{"result":{"status":200,"data":["other-id"]}}"""))
        assertFalse(confirms("""{"result":{"data":["moment-under-test"],"errors":["rejected"]}}"""))
        assertFalse(confirms("""{"result":{"data":["moment-under-test"],"success":false}}"""))
        assertFalse(confirms("""{"result":{"status":200}}"""))
    }

    @Test fun otherEndpointsRetainExplicitStatusWithoutAnIdArray() {
        assertTrue(confirms("""{"result":{"status":200}}""", false))
        assertTrue(confirms("""{"result":{"success":true}}""", false))
        assertFalse(confirms("""{"result":{}}""", false))
        assertFalse(confirms("""{"result":{"status":200,"data":[]}}""", false))
        assertFalse(confirms("""{"result":{"status":200,"data":false}}""", false))
    }
}
