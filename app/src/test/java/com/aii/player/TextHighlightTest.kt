package com.aii.player

import androidx.compose.ui.graphics.Color
import com.aii.player.ui.components.buildHighlightedText
import com.aii.player.ui.theme.HighlightRed
import com.aii.player.ui.theme.SongBlue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextHighlightTest {

    @Test
    fun buildHighlightedText_marksAllCaseInsensitiveMatchesInRed() {
        val result = buildHighlightedText(
            text = "Blue Sky blue Night",
            query = "BLUE",
            baseColor = SongBlue
        )

        assertEquals("Blue Sky blue Night", result.text)
        assertEquals(2, result.spanStyles.size)
        assertEquals(0, result.spanStyles[0].start)
        assertEquals(4, result.spanStyles[0].end)
        assertEquals(HighlightRed, result.spanStyles[0].item.color)
        assertEquals(9, result.spanStyles[1].start)
        assertEquals(13, result.spanStyles[1].end)
        assertEquals(HighlightRed, result.spanStyles[1].item.color)
    }

    @Test
    fun buildHighlightedText_blankQueryReturnsPlainTextWithZeroSpans() {
        val result = buildHighlightedText(
            text = "Track Title",
            query = "   ",
            baseColor = Color.White
        )

        assertEquals("Track Title", result.text)
        assertTrue(result.spanStyles.isEmpty())
    }
}
