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
 * Continuous 120FPS scroll-driven visibility controller for the top search bar and bottom tab bar:
 * - Scrolling DOWN the list (consumed.y < 0, viewing lower items):
 *     smoothly hides the top bar (0f -> 1f) and reveals the bottom bar (-> 0f).
 * - Scrolling UP the list (consumed.y > 0, returning toward top):
 *     smoothly hides the bottom bar (0f -> 1f) and reveals the top bar (-> 0f).
 *
 * Updates happen synchronously inside onPostScroll with zero relayout and zero recomposition
 * when read exclusively inside graphicsLayer {} lambdas, followed by a velocity-free smooth
 * spring settle when scrolling stops so bars never remain awkwardly half-clipped.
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

    private var settleJob: Job? = null

    /**
     * Pure scroll delta accumulator (exposed for deterministic unit testing).
     * Negative [consumedDeltaY] = scrolling down the list; positive = scrolling up.
     */
    fun onScrollConsumed(consumedDeltaY: Float) {
        if (abs(consumedDeltaY) < 0.01f) return
        settleJob?.cancel()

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

    fun settleSmoothly() {
        val topTarget = if (topBarHidden >= 0.48f) 1f else 0f
        val bottomTarget = if (bottomBarHidden >= 0.48f) 1f else 0f
        animateBarsTo(topTarget, bottomTarget)
    }

    fun revealAll() {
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
                stiffness = 380f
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
            onScrollConsumed(consumed.y)
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            settleSmoothly()
            return Velocity.Zero
        }
    }
}

@Composable
fun rememberScrollChromeState(): ScrollChromeState {
    val scope = rememberCoroutineScope()
    return remember(scope) { ScrollChromeState(scope) }
}
