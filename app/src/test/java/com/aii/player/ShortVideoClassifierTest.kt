package com.aii.player

import com.aii.player.data.model.ShortVideoClassifier
import com.aii.player.data.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortVideoClassifierTest {

    private fun makeVideo(id: Long, width: Int, height: Int): VideoItem = VideoItem(
        id = id,
        uriString = "content://media/external/video/media/$id",
        title = "Video $id",
        displayName = "video_$id.mp4",
        durationMs = 45_000L,
        mimeType = "video/mp4",
        sizeBytes = 4_000_000L,
        dateAddedSec = 1_700_000_000L + id,
        width = width,
        height = height,
        relativePath = "Movies/"
    )

    @Test
    fun isShortAspectRatio_selectsVerticalShortRatiosAndRejectsLandscapeOrSquare() {
        // Standard 9:16 and tall smartphone vertical Shorts
        assertTrue(ShortVideoClassifier.isShortAspectRatio(1080, 1920))
        assertTrue(ShortVideoClassifier.isShortAspectRatio(720, 1280))
        assertTrue(ShortVideoClassifier.isShortAspectRatio(2160, 3840))
        assertTrue(ShortVideoClassifier.isShortAspectRatio(1080, 2160))
        assertTrue(ShortVideoClassifier.isShortAspectRatio(1080, 1620))

        // Reject landscape, square, 4:5, 3:4, and invalid dimensions
        assertFalse(ShortVideoClassifier.isShortAspectRatio(1920, 1080))
        assertFalse(ShortVideoClassifier.isShortAspectRatio(1280, 720))
        assertFalse(ShortVideoClassifier.isShortAspectRatio(1080, 1080))
        assertFalse(ShortVideoClassifier.isShortAspectRatio(1080, 1350))
        assertFalse(ShortVideoClassifier.isShortAspectRatio(1080, 1440))
        assertFalse(ShortVideoClassifier.isShortAspectRatio(0, 0))
    }

    @Test
    fun effectiveDimensions_transposesRotatedVerticalVideos() {
        val (w90, h90) = ShortVideoClassifier.effectiveDimensions(1920, 1080, 90)
        assertEquals(1080, w90)
        assertEquals(1920, h90)
        assertTrue(ShortVideoClassifier.isShortAspectRatio(w90, h90))

        val (w270, h270) = ShortVideoClassifier.effectiveDimensions(3840, 2160, 270)
        assertEquals(2160, w270)
        assertEquals(3840, h270)
        assertTrue(ShortVideoClassifier.isShortAspectRatio(w270, h270))

        val (w0, h0) = ShortVideoClassifier.effectiveDimensions(1920, 1080, 0)
        assertEquals(1920, w0)
        assertEquals(1080, h0)
        assertFalse(ShortVideoClassifier.isShortAspectRatio(w0, h0))
    }

    @Test
    fun partitionLandscapeFirst_placesLandscapeVideosTopAndGroupsShortsBelow() {
        val mixed = listOf(
            makeVideo(1, 1080, 1920), // Short A
            makeVideo(2, 1920, 1080), // Landscape 1
            makeVideo(3, 720, 1280),  // Short B
            makeVideo(4, 3840, 2160), // Landscape 2
            makeVideo(5, 1080, 1080)  // Square (non-short)
        )

        val (top, bottomShorts) = ShortVideoClassifier.partitionLandscapeFirst(mixed)
        assertEquals(listOf(2L, 4L, 5L), top.map { it.id })
        assertEquals(listOf(1L, 3L), bottomShorts.map { it.id })
        assertEquals(listOf(2L, 4L, 5L, 1L, 3L), ShortVideoClassifier.orderLandscapeFirst(mixed).map { it.id })
    }
}
