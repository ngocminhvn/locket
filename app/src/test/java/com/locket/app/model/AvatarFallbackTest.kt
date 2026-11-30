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

    @Test fun initialsSupportInternationalScripts() {
        assertEquals("ÉD", AvatarFallback.initials("Élodie Dupont"))
        assertEquals("ИП", AvatarFallback.initials("Иван Петров"))
        assertEquals("Ан", AvatarFallback.initials("Анна"))
        assertEquals("ΑΠ", AvatarFallback.initials("Αλέξανδρος Παππάς"))
        assertEquals("王小", AvatarFallback.initials("王小明"))
        assertEquals("山太", AvatarFallback.initials("山田 太郎"))
        assertEquals("さく", AvatarFallback.initials("さくら"))
        assertEquals("김민", AvatarFallback.initials("김민수"))
        assertEquals("김민", AvatarFallback.initials("김 민수"))
        assertEquals("กิต", AvatarFallback.initials("กิตติ"))
        assertEquals("مُحَ", AvatarFallback.initials("مُحَمَّد"))
        assertEquals("דא", AvatarFallback.initials("דוד אברהם"))
        assertEquals("रीना", AvatarFallback.initials("रीना"))
        assertEquals("𠮷野", AvatarFallback.initials("𠮷野家"))
        assertEquals("がく", AvatarFallback.initials("か\u3099くせい"))
        assertEquals("李", AvatarFallback.initials("李"))
        assertEquals("Am", AvatarFallback.initials("✨Ammy123"))
    }
}
