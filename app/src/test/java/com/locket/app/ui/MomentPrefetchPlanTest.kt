package com.locket.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class MomentPrefetchPlanTest {
    @Test
    fun eightAheadAndThreeBehind() {
        val plan = momentPrefetchPlan(30, 10, 10, 8, true)
        assertEquals(listOf(10), plan.urgent)
        assertEquals((11..18).toList() + listOf(9, 8, 7), plan.nearby)
    }

    @Test
    fun reverseDirectionAndTargetArePrioritizedWithoutDuplicates() {
        val plan = momentPrefetchPlan(30, 10, 8, 8, false)
        assertEquals(listOf(10, 8), plan.urgent)
        assertEquals(listOf(9, 7, 6, 5, 4, 3, 2, 11, 12, 13), plan.nearby)
    }

    @Test
    fun distantTargetAddsNeighborsAfterTheCurrentWindow() {
        val plan = momentPrefetchPlan(32, 4, 24, 8, true)
        assertEquals(listOf(4, 24), plan.urgent)
        assertEquals((5..12).toList() + listOf(3, 2, 1) + (25..29), plan.nearby)
    }

    @Test
    fun cameraAndEmptyFeedStayInBounds() {
        assertEquals((0..7).toList(), momentPrefetchPlan(20, -1, -1, 8, true).nearby)
        assertEquals(MomentPrefetchPlan(emptyList(), emptyList()), momentPrefetchPlan(0, -1, -1, 8, true))
    }
}
