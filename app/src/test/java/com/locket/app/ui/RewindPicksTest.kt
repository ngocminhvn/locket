package com.locket.app.ui

import com.locket.app.model.Moment
import org.junit.Assert.*
import org.junit.Test
import java.time.YearMonth
import java.time.ZoneId

class RewindPicksTest {
    @Test fun monthUsesEpochMillisAndLocalTimezone() {
        val range = rewindMonthRange(YearMonth.of(2026, 11), ZoneId.of("Asia/Ho_Chi_Minh"))
        assertEquals(1793466000000L, range.first)
        assertEquals(1796058000000L, range.second)
    }

    @Test fun sampleIsBoundedDeduplicatedAndBiasedToOwner() {
        val rows = List(200) { i -> Moment("id$i", if (i < 80) "me" else "friend", "", thumbnailUrl = "test", timestampSeconds = 1000L + i) }
        val result = finalizeRewindPicks(rows + rows.first(), "me", 1000000L, 1200000L, 120)
        assertEquals(120, result.size)
        assertEquals(60, result.count { it.userUid == "me" })
        assertEquals(120, result.map { it.id }.distinct().size)
        assertEquals(result.map { it.timestampSeconds }.sorted(), result.map { it.timestampSeconds })
        assertTrue(finalizeRewindPicks(rows, "me", 0, 1000).isEmpty())
    }
}
