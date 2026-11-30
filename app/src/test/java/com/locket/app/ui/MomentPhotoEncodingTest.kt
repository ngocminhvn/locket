package com.locket.app.ui

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class MomentPhotoEncodingTest {
    @Test fun smallOriginalIsCopiedExactly() {
        val original = ByteArray(52_001) { (it % 251).toByte() }
        assertArrayEquals(original, readSmallMomentOriginal(ByteArrayInputStream(original)))
    }

    @Test fun acceptsOneByteBelowLimit() {
        val original = ByteArray(MOMENT_IMAGE_LIMIT - 1) { (it % 251).toByte() }
        assertArrayEquals(original, readSmallMomentOriginal(ByteArrayInputStream(original)))
    }

    @Test fun rejectsExactLimitAndLargerFiles() {
        assertNull(readSmallMomentOriginal(ByteArrayInputStream(ByteArray(MOMENT_IMAGE_LIMIT))))
        assertNull(readSmallMomentOriginal(ByteArrayInputStream(ByteArray(MOMENT_IMAGE_LIMIT + 1))))
    }

    @Test fun rejectsEmptyInput() {
        assertNull(readSmallMomentOriginal(ByteArrayInputStream(byteArrayOf())))
    }

    @Test fun maximumQualityNeedsOnlyOneAttempt() {
        val attempts = mutableListOf<Int>()
        val result = findPhotoQuality { q -> attempts += q; byteArrayOf(q.toByte()) }
        assertArrayEquals(byteArrayOf(100.toByte()), result)
        assertEquals(listOf(100), attempts)
    }

    @Test fun adaptiveSearchKeepsHighestFittingLadderQuality() {
        for (limit in listOf(0, 65, 75, 85, 90, 95, 100)) {
            val attempts = mutableListOf<Int>()
            val result = findPhotoQuality { q ->
                attempts += q
                if (q <= limit) byteArrayOf(q.toByte()) else null
            }
            if (limit == 0) assertNull(result)
            else assertArrayEquals(byteArrayOf(limit.toByte()), result)
            assertTrue("Attempts: $attempts", attempts.size <= 4)
            assertEquals(attempts.size, attempts.distinct().size)
        }
    }
}
