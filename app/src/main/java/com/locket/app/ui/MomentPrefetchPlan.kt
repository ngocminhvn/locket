package com.locket.app.ui

internal data class MomentPrefetchPlan(val urgent: List<Int>, val nearby: List<Int>)

/** Current and target first; 8 in the scrolling direction, 3 opposite. */
internal fun momentPrefetchPlan(size: Int, current: Int, target: Int, count: Int, forward: Boolean): MomentPrefetchPlan {
    val positions = 0 until size
    val urgent = buildList(2) {
        if (current in positions) add(current)
        if (target != current && target in positions) add(target)
    }
    val step = if (forward) 1 else -1
    val nearby = LinkedHashSet<Int>()
    fun addPosition(position: Int) {
        if (position in positions && position != current && position != target) nearby.add(position)
    }
    for (offset in 1..count) addPosition(current + step * offset)
    for (offset in 1..3) addPosition(current - step * offset)
    if (target != current) {
        for (offset in 1..5) addPosition(target + step * offset)
    }
    return MomentPrefetchPlan(urgent, nearby.toList())
}
