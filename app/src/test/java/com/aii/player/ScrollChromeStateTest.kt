package com.aii.player

import com.aii.player.ui.components.ScrollChromeState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrollChromeStateTest {

    @Test
    fun scrollDownHidesTopBarAndRevealsBottomBar_scrollUpHidesBottomBarAndRevealsTopBar() {
        val state = ScrollChromeState(CoroutineScope(Dispatchers.Unconfined)).apply {
            topBarHeightPx = 100f
            bottomBarHeightPx = 100f
        }

        assertEquals(0f, state.topBarHidden, 0.001f)
        assertEquals(0f, state.bottomBarHidden, 0.001f)

        // Scroll DOWN the list (consumedDeltaY < 0): top bar smoothly hides, bottom bar stays visible
        state.onScrollConsumed(-50f)
        assertEquals(0.5f, state.topBarHidden, 0.001f)
        assertEquals(0f, state.bottomBarHidden, 0.001f)

        state.onScrollConsumed(-80f)
        assertEquals(1f, state.topBarHidden, 0.001f)
        assertEquals(0f, state.bottomBarHidden, 0.001f)

        // Scroll UP toward top (consumedDeltaY > 0): bottom bar smoothly hides, top bar smoothly returns
        state.onScrollConsumed(60f)
        assertEquals(0.4f, state.topBarHidden, 0.001f)
        assertEquals(0.6f, state.bottomBarHidden, 0.001f)

        state.onScrollConsumed(60f)
        assertEquals(0f, state.topBarHidden, 0.001f)
        assertEquals(1f, state.bottomBarHidden, 0.001f)

        // Scroll DOWN again: bottom bar smoothly reveals, top bar smoothly hides
        state.onScrollConsumed(-100f)
        assertTrue(state.topBarHidden > 0.99f)
        assertTrue(state.bottomBarHidden < 0.01f)
    }

    @Test
    fun lightUpwardScroll_settlesBottomTabBarEffortlesslyToMinimized() {
        val state = ScrollChromeState(CoroutineScope(Dispatchers.Unconfined)).apply {
            topBarHeightPx = 100f
            bottomBarHeightPx = 100f
        }

        // Only 25% upward scroll should still snap bottom tab bar to fully minimized (1f)
        state.onScrollConsumed(25f)
        val (topTarget, bottomTarget) = state.computeSettleTargets(flingVelocityY = 180f)
        assertEquals(0f, topTarget, 0.001f)
        assertEquals(1f, bottomTarget, 0.001f)
    }
}
