package com.locket.app.ui

import com.locket.app.model.MOMENT_OVERLAYS_MISSING
import com.locket.app.model.Moment
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.*
import org.junit.Test

class SharedMomentIndexTest {
    private fun row(id: String, owner: String, time: String) = Moment(
        id, owner, "", thumbnailUrl =
            "https://storage.googleapis.com/locket-img/users/$owner/moments/thumbnails/$id.jpg?token=a",
        timestampSeconds = Instant.parse(time).epochSecond
    )

    @Test fun deltaChangesDayAndOwnerWhileSharingUnaffectedOwner() {
        val edited = row("edited", "self", "2024-11-03T05:59:00Z")
        val sameDay = row("other", "self", "2024-11-03T05:00:00Z")
        val untouched = row("friend", "friend", "2024-11-03T05:30:00Z")
        val before = MomentIndex(ZoneOffset.UTC).update(listOf(edited, sameDay, untouched), emptySet())
        val moved = edited.copy(timestampSeconds = edited.timestampSeconds - 86_400)
        val after = before.update(listOf(moved), emptySet())
        assertEquals(edited, before.onDay("self", LocalDate.of(2024, 11, 3)))
        assertEquals(sameDay, after.onDay("self", LocalDate.of(2024, 11, 3)))
        assertEquals(moved, after.onDay("self", LocalDate.of(2024, 11, 2)))
        assertSame(before.byOwner("friend"), after.byOwner("friend"))
        assertEquals(moved, after.resolve(null, moved.thumbnailUrl.replace("token=a", "token=b")).moment)
        assertNull(after.update(emptyList(), setOf(moved.id)).resolve(moved.id, moved.thumbnailUrl).moment)
        val anotherZone = after.withZone(ZoneId.of("America/Los_Angeles"))
        assertEquals(sameDay, anotherZone.onDay("self", LocalDate.of(2024, 11, 2)))
        assertSame(after.byOwner("friend"), anotherZone.byOwner("friend"))
    }

    @Test fun partialLiveUpdateReconcilesWithUnloadedRoomRow() {
        val cold = row("old", "owner", "2024-11-03T05:59:00Z").copy(overlaysJson = "[{\"future\":true}]")
        val patch = cold.copy(overlaysJson = "[]", caption = "new", missingFields = MOMENT_OVERLAYS_MISSING)
        val delta = mergeMomentDelta(emptyList(), listOf(patch), emptySet(), emptySet(), emptySet(), mapOf(cold.id to cold))
        assertEquals(cold.overlaysJson, delta.upserts.single().overlaysJson)
        assertEquals("new", delta.upserts.single().caption)
    }

    @Test fun resettingAccountDoesNotRetainIndexedIdsOrUrls() {
        val old = row("old", "old-account", "2024-11-03T05:59:00Z")
        val previous = MomentIndex(ZoneOffset.UTC).update(listOf(old), emptySet())
        assertEquals(old, previous.resolve(old.id, old.thumbnailUrl).moment)
        val next = MomentIndex(previous.zone)
        assertTrue(next.byOwner(old.userUid).isEmpty())
        assertNull(next.resolve(old.id, null).moment)
        assertNull(next.resolve(null, old.thumbnailUrl).moment)
    }
}
