package com.locket.app.ui

import com.locket.app.storage.db.countOwnStreak
import com.locket.app.ui.screens.chatReceiptStatus
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class StreakAndReceiptTest {
    @Test fun streakUsesCalendarDaysAndStopsAtTheFirstMissingDay() = runBlocking {
        val today = LocalDate.of(2024, 11, 4)
        val cachedDays = setOf(today.minusDays(1), today.minusDays(2), today.minusDays(4))
        assertEquals(2, countOwnStreak(today) { it in cachedDays })
        assertEquals(3, countOwnStreak(today) { it == today || it in cachedDays })
        assertEquals(0, countOwnStreak(today) { it == today.minusDays(2) })
    }

    @Test fun receiptsRequireActualServerProgress() {
        assertEquals(0, chatReceiptStatus(0, 200, 200))
        assertEquals(0, chatReceiptStatus(100, 99, null))
        assertEquals(1, chatReceiptStatus(100, null, 100))
        assertEquals(2, chatReceiptStatus(100, 100, 200))
    }
}
