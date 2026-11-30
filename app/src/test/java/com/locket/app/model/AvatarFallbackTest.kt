package com.locket.app.model

import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarFallbackTest {
    @Test fun initialsPreserveVietnameseLetters() {
        assertEquals("TĐ", AvatarFallback.initials("tâm đỗ"))
        assertEquals("NÁ", AvatarFallback.initials("  ngọc   ánh  "))
        assertEquals("M", AvatarFallback.initials("minh"))
        assertEquals("?", AvatarFallback.initials("   "))
    }
}
