package com.locket.app.ui

import com.locket.app.model.MOMENT_CAPTION_MISSING
import com.locket.app.model.MOMENT_VIDEO_MISSING
import com.locket.app.model.Moment
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MomentDeltaTest {
    private fun row(id: String, time: Long = 10, owner: String = "owner") =
        Moment(id = id, userUid = owner, userName = owner, thumbnailUrl = "fixture", timestampSeconds = time)

    @Test
    fun noOpPreservesSnapshotAndWritesNothing() {
        val rows = listOf(row("z"), row("a"))
        val delta = mergeMomentDelta(rows, listOf(rows.last().copy()), emptySet(), emptySet(), emptySet())
        assertSame(rows, delta.moments)
        assertTrue(delta.upserts.isEmpty())
        assertTrue(delta.deleted.isEmpty())
    }

    @Test
    fun reconcilesPatchThenExplicitClearAndSharesUntouchedRow() {
        val untouched = row("untouched", 20)
        val old = row("patch").copy(caption = "old", videoUrl = "fixture-video")
        val missing = old.copy(caption = "", videoUrl = null, missingFields = MOMENT_CAPTION_MISSING or MOMENT_VIDEO_MISSING)
        val clear = missing.copy(missingFields = MOMENT_VIDEO_MISSING)
        val delta = mergeMomentDelta(listOf(untouched, old), listOf(missing, clear), emptySet(), emptySet(), emptySet())
        assertSame(untouched, delta.moments.first())
        assertEquals(listOf(old.copy(caption = "")), delta.upserts)
    }

    @Test
    fun reordersEqualTimestampsAndDoesNotReviveTombstones() {
        val current = listOf(row("z", 20), row("y"), row("x", 8), row("w", 7, "hidden"))
        val incoming = listOf(row("x", 10), row("y"), row("new", 10), row("w", 7, "hidden"))
        val delta = mergeMomentDelta(current, incoming, setOf("y"), setOf("y"), setOf("hidden"))
        assertEquals(listOf("z", "x", "new"), delta.moments.map { it.id })
        assertEquals(setOf("x", "new"), delta.upserts.map { it.id }.toSet())
        assertEquals(setOf("y", "w"), delta.deleted)
        val oldPage = mergeMomentDelta(delta.moments, listOf(row("y")), emptySet(), setOf("y"), emptySet())
        assertSame(delta.moments, oldPage.moments)
    }

    @Test
    fun restReadSeesOnlyConcurrentLiveChanges() = runBlocking {
        val fence = MomentReadFence()
        val started = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val read = async {
            fence.track { outdated ->
                started.complete(Unit)
                proceed.await()
                outdated.toSet()
            }
        }
        started.await()
        fence.invalidate(listOf(row("changed")), setOf("deleted"))
        proceed.complete(Unit)
        assertEquals(setOf("changed", "deleted"), read.await())
        fence.track { assertTrue(it.isEmpty()) }
    }
}
