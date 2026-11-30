package com.locket.app.api

import org.junit.Assert.*
import org.junit.Test

class PostMomentResponseTest {
    @Test fun acceptsMissingStatusWithCanonicalUid() {
        val result = parsePostMomentResponse(200, """{"result":{"data":{"canonical_uid":"moment-1"}}}""")
        assertTrue(result.success)
        assertEquals("moment-1", result.momentId)
    }

    @Test fun acceptsNullStatusAndErrors() {
        assertTrue(parsePostMomentResponse(200,
            """{"result":{"status":null,"errors":null,"data":[{"canonical_uid":"moment-2"}]}}""").success)
    }

    @Test fun acceptsExplicitSuccessStatus() {
        assertTrue(parsePostMomentResponse(200,
            """{"result":{"status":200,"errors":[],"canonical_uid":"moment-3"}}""").success)
    }

    @Test fun rejectsExplicitErrorsEvenWhenUidPresent() {
        val result = parsePostMomentResponse(200,
            """{"result":{"status":403,"errors":[{"code":"DENIED","message":"Permission denied"}],"data":{"canonical_uid":"moment-4"}}}""")
        assertFalse(result.success)
        assertTrue(result.errorMessage.orEmpty().contains("HTTP 200"))
        assertTrue(result.errorMessage.orEmpty().contains("DENIED"))
    }

    @Test fun rejectsMissingUidAndHttpFailure() {
        assertFalse(parsePostMomentResponse(200, """{"result":{"data":{}}}""").success)
        assertFalse(parsePostMomentResponse(403, """{"error":{"message":"Forbidden"}}""").success)
        assertFalse(parsePostMomentResponse(200, "not json").success)
        assertFalse(parsePostMomentResponse(200, """{"error":{"message":"Forbidden"},"result":{"canonical_uid":"x"}}""").success)
    }

    @Test fun redactsCredentialsFromErrorDetails() {
        val result = parsePostMomentResponse(403,
            """{"error":{"message":"denied","idToken":"private-token","url":"https://example.com/a?alt=media&token=private-url"}}""")
        val detail = result.errorMessage.orEmpty()
        assertTrue(detail.contains("denied"))
        assertFalse(detail.contains("private-token"))
        assertFalse(detail.contains("private-url"))
    }
}
