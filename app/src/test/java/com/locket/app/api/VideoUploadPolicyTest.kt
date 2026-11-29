package com.locket.app.api

import org.junit.Assert.*
import org.junit.Test

class VideoUploadPolicyTest {
    @Test fun smallVideoIsNotEncoded() {
        assertNull(VideoUploadPolicy.bitrate(2_000_000, 20_000))
        assertNull(VideoUploadPolicy.bitrate(20_000_000, 21_000))
        assertTrue(VideoUploadPolicy.bitrate(20_000_000, 20_000)!! in 2_000_000..3_000_000)
    }
    @Test fun chunksAndResumeUseServerOffset() {
        val total = 2_500_000L
        assertEquals(1_048_576, VideoUploadPolicy.nextChunk(0, total, 262_144))
        assertEquals(402_848, VideoUploadPolicy.nextChunk(2_097_152, total, 262_144))
        assertEquals(0, VideoUploadPolicy.nextChunk(total, total, 262_144))
        assertEquals(1_048_576L, VideoUploadPolicy.acknowledged("1048576", total))
        assertThrows(IllegalArgumentException::class.java) { VideoUploadPolicy.acknowledged("2500001", total) }
        assertThrows(IllegalArgumentException::class.java) { VideoUploadPolicy.nextChunk(1, total, 262_144) }
    }
}
