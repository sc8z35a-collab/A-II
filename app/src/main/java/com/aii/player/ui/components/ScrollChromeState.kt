package com.aii.player.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Continuous frame-synced scroll-driven visibility controller for the top search bar and bottom tab bar:
 * - Scrolling DOWN the list (consumed.y < 0, viewing lower items):
 *     smoothly hides the top bar (0f -> 1f) and reveals the bottom bar (-> 0f).
 * - Scrolling UP the list (consumed.y > 0, returning toward top):
 *     effortlessly hides/minimizes the bottom tab bar (0f -> 1f) and reveals the top bar (-> 0f).
 *
 * Uses responsive directional sensitivity and velocity-aware snapping so even a light upward
 * scroll cleanly minimizes the bottom tab bar without bouncing back.
 */
@Stable
class ScrollChromeState(
    private val scope: CoroutineScope
) {
    var topBarHeightPx: Float by mutableFloatStateOf(160f)
    var bottomBarHeightPx: Float by mutableFloatStateOf(140f)

    /** 0f = fully visible, 1f = completely slid off-screen upward */
    var topBarHidden: Float by mutableFloatStateOf(0f)
        private set

    /** 0f = fully visible, 1f = completely slid off-screen downward */
    var bottomBarHidden: Float by mutableFloatStateOf(0f)
        private set

    private var lastScrollDirectionY: Float = 0f
    private var settleJob: Job? = null

    /**
     * Pure 1:1 scroll delta accumulator (exposed for deterministic unit testing).
     * Negative [consumedDeltaY] = scrolling down the list; positive = scrolling up.
     */
    fun onScrollConsumed(consumedDeltaY: Float) {
        if (abs(consumedDeltaY) < 0.01f) return
        settleJob?.cancel()
        lastScrollDirectionY = consumedDeltaY

        val topDenom = topBarHeightPx.coerceAtLeast(1f)
        val bottomDenom = bottomBarHeightPx.coerceAtLeast(1f)

        if (consumedDeltaY < 0f) {
            // Scrolling DOWN through the list -> hide top bar, reveal bottom bar
            val downPx = -consumedDeltaY
            topBarHidden = (topBarHidden + downPx / topDenom).coerceIn(0f, 1f)
            bottomBarHidden = (bottomBarHidden - downPx / bottomDenom).coerceIn(0f, 1f)
        } else {
            // Scrolling UP toward the top -> hide bottom bar, reveal top bar
            val upPx = consumedDeltaY
            bottomBarHidden = (bottomBarHidden + upPx / bottomDenom).coerceIn(0f, 1f)
            topBarHidden = (topBarHidden - upPx / topDenom).coerceIn(0f, 1f)
        }
    }

    /**
     * Pure settle target calculation (topTarget, bottomTarget) exposed for deterministic unit testing.
     * Lower threshold (0.20f) when hiding on upward scroll makes minimizing tabs effortless.
     */
    fun computeSettleTargets(flingVelocityY: Float = 0f): Pair<Float, Float> {
        val scrollingUp = flingVelocityY > 120f || (abs(flingVelocityY) <= 120f && lastScrollDirectionY > 0f)
        val scrollingDown = flingVelocityY < -120f || (abs(flingVelocityY) <= 120f && lastScrollDirectionY < 0f)

        val topTarget = when {
            scrollingDown && topBarHidden >= 0.25f -> 1f
            scrollingUp && topBarHidden <= 0.78f -> 0f
            else -> if (topBarHidden >= 0.45f) 1f else 0f
        }
        val bottomTarget = when {
            scrollingUp && bottomBarHidden >= 0.20f -> 1f
            scrollingDown && bottomBarHidden <= 0.78f -> 0f
            else -> if (bottomBarHidden >= 0.42f) 1f else 0f
        }
        return topTarget to bottomTarget
    }

    /**
     * Velocity- and direction-aware smooth snap when scrolling/flinging finishes.
     */
    fun settleSmoothly(flingVelocityY: Float = 0f) {
        val (topTarget, bottomTarget) = computeSettleTargets(flingVelocityY)
        animateBarsTo(topTarget, bottomTarget)
    }

    fun revealAll() {
        lastScrollDirectionY = 0f
        animateBarsTo(topTarget = 0f, bottomTarget = 0f)
    }

    private fun animateBarsTo(topTarget: Float, bottomTarget: Float) {
        if (abs(topBarHidden - topTarget) < 0.002f && abs(bottomBarHidden - bottomTarget) < 0.002f) {
            topBarHidden = topTarget
            bottomBarHidden = bottomTarget
            return
        }
        settleJob?.cancel()
        settleJob = scope.launch {
            val spec = spring<Float>(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = 400f
            )
            launch {
                animate(
                    initialValue = topBarHidden,
                    targetValue = topTarget,
                    animationSpec = spec
                ) { value, _ ->
                    topBarHidden = value
                }
            }
            launch {
                animate(
                    initialValue = bottomBarHidden,
                    targetValue = bottomTarget,
                    animationSpec = spec
                ) { value, _ ->
                    bottomBarHidden = value
                }
            }
        }
    }

    val nestedScrollConnection: NestedScrollConnection = object : NestedScrollConnection {
        override fun onPostScroll(
            consumed: Offset,
            available: Offset,
            source: NestedScrollSource
        ): Offset {
            val dy = consumed.y
            if (abs(dy) >= 0.01f) {
                // Amplify upward-scroll minimization so even a gentle upward drag smoothly hides the tab bar
                val boosted = if (dy > 0f) dy * 1.85f else dy * 1.25f
                onScrollConsumed(boosted)
            }
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            settleSmoothly(consumed.y)
            return Velocity.Zero
        }
    }
}

@Composable
fun rememberScrollChromeState(): ScrollChromeState {
    val scope = rememberCoroutineScope()
    return remember(scope) { ScrollChromeState(scope) }
}
