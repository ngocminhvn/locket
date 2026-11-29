package com.locket.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.runtime.Composable
import kotlin.math.abs
import kotlin.math.roundToInt

/** Keep native finger tracking and velocity-based fling. Only tune the final snap. */
internal fun locketPageSnap() = tween<Float>(durationMillis = 210, easing = FastOutSlowInEasing)

@Composable
internal fun locketPagerFling(state: PagerState) = PagerDefaults.flingBehavior(
    state = state,
    pagerSnapDistance = PagerSnapDistance.atMost(1),
    snapAnimationSpec = tween<Float>(durationMillis = 210, easing = FastOutSlowInEasing),
    snapPositionalThreshold = 0.40f
)

/** Short remaining distances settle faster; Compose cancels an older scroll on new input. */
internal suspend fun PagerState.animateLocketPage(page: Int) {
    val distance = abs(page - (currentPage + currentPageOffsetFraction))
    val duration = (110 + 120 * distance.coerceIn(0f, 1f)).roundToInt()
    animateScrollToPage(page, animationSpec = tween(duration, easing = FastOutSlowInEasing))
}

/** Only custom camera pull-down needs explicit direction locking; native pagers arbitrate normal drags. */
internal enum class TouchAxis { Undecided, Horizontal, Vertical }

internal fun resolveTouchAxis(dx: Float, dy: Float, slop: Float): TouchAxis {
    if (maxOf(abs(dx), abs(dy)) < slop) return TouchAxis.Undecided
    return when {
        abs(dx) > abs(dy) * 1.3f -> TouchAxis.Horizontal
        abs(dy) > abs(dx) * 1.3f -> TouchAxis.Vertical
        else -> TouchAxis.Undecided
    }
}
