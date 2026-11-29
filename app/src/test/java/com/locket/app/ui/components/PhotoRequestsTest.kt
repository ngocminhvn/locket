package com.locket.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PhotoRequestsTest {
    @Test fun sameUrlAndSizeShareDecodedKey() {
        assertEquals(photoMemoryKey("https://example.invalid/photo?t=1", 900),
            photoMemoryKey("https://example.invalid/photo?t=1", 900))
    }
    @Test fun sizeAndSignedUrlRemainDistinct() {
        val url = "https://example.invalid/photo?t=1"
        assertNotEquals(photoMemoryKey(url, 900), photoMemoryKey(url, 120))
        assertNotEquals(photoMemoryKey(url, 900), photoMemoryKey("https://example.invalid/photo?t=2", 900))
        assertEquals(photoMemoryKey(url, 1), photoMemoryKey(url, 0))
    }
}
