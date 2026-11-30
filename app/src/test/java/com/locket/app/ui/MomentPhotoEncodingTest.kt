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
}
