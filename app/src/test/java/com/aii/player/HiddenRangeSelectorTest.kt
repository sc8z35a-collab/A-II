package com.aii.player

import com.aii.player.ui.screens.HiddenRangeSelector
import org.junit.Assert.assertEquals
import org.junit.Test

class HiddenRangeSelectorTest {

    private val uris = (0..9).map { "content://media/external/video/media/$it" }

    @Test
    fun applyRange_selectsForwardAndBackwardAndRetractsOvershootCleanly() {
        val base = setOf(uris[0])

        // Drag forward from index 2 -> 6
        val forward = HiddenRangeSelector.applyRange(
            baseSelection = base,
            orderedUris = uris,
            startIndex = 2,
            currentIndex = 6,
            select = true
        )
        assertEquals(setOf(uris[0], uris[2], uris[3], uris[4], uris[5], uris[6]), forward)

        // Retract finger back to index 4 -> items 5 and 6 cleanly unselect while base[0] stays
        val retracted = HiddenRangeSelector.applyRange(
            baseSelection = base,
            orderedUris = uris,
            startIndex = 2,
            currentIndex = 4,
            select = true
        )
        assertEquals(setOf(uris[0], uris[2], uris[3], uris[4]), retracted)

        // Drag upward (reverse) from index 5 -> 3
        val backward = HiddenRangeSelector.applyRange(
            baseSelection = emptySet(),
            orderedUris = uris,
            startIndex = 5,
            currentIndex = 3,
            select = true
        )
        assertEquals(setOf(uris[3], uris[4], uris[5]), backward)
    }

    @Test
    fun applyRange_batchDeselectsWhenStartingOnAlreadySelectedItem() {
        val base = setOf(uris[1], uris[2], uris[3], uris[4], uris[7])

        val afterDeselect = HiddenRangeSelector.applyRange(
            baseSelection = base,
            orderedUris = uris,
            startIndex = 2,
            currentIndex = 4,
            select = false
        )
        assertEquals(setOf(uris[1], uris[7]), afterDeselect)
    }
}
