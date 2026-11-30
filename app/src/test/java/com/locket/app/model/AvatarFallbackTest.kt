package com.locket.app.model

import org.junit.Assert.assertEquals
import org.junit.Test

class AvatarFallbackTest {
    @Test fun initialsPreserveCaseAndVietnameseLetters() {
        assertEquals("NM", AvatarFallback.initials("Ngọc Minh"))
        assertEquals("tđ", AvatarFallback.initials("tâm đỗ"))
        assertEquals("Am", AvatarFallback.initials("Ammy"))
        assertEquals("ná", AvatarFallback.initials("  ngọc   ánh  "))
        assertEquals("mi", AvatarFallback.initials("minh"))
        assertEquals("NĐ", AvatarFallback.initials("Nguyễn-Đỗ"))
        assertEquals("AB", AvatarFallback.initials("A B C"))
        assertEquals("Ám", AvatarFallback.initials("A\u0301mmy"))
        assertEquals("X", AvatarFallback.initials("X"))
        assertEquals("?", AvatarFallback.initials("123 😊"))
        assertEquals("?", AvatarFallback.initials("   "))
    }
}
