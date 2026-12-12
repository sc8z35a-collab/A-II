package com.aii.player

import com.aii.player.playback.LosslessFrameExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LosslessFrameExtractorTest {

    @Test
    fun unzoomedVideo_returnsExactFullNativeResolutionFrameWithZeroCrop() {
        val rect = LosslessFrameExtractor.computeNativeCropRect(
            frameWidth = 3840,
            frameHeight = 2160,
            zoomScale = 1f,
            panOffsetX = 0f,
            panOffsetY = 0f,
            stageWidthPx = 1080f,
            stageHeightPx = 2400f,
            videoBoxWidthPx = 1080f,
            videoBoxHeightPx = 607.5f
        )
        assertEquals(0, rect.left)
        assertEquals(0, rect.top)
        assertEquals(3840, rect.width)
        assertEquals(2160, rect.height)
    }

    @Test
    fun centered2xZoomOn16by9Landscape_cropsExactCenterHalfHorizontallyAndVertically() {
        val rect = LosslessFrameExtractor.computeNativeCropRect(
            frameWidth = 3840,
            frameHeight = 2160,
            zoomScale = 2f,
            panOffsetX = 0f,
            panOffsetY = 0f,
            stageWidthPx = 1920f,
            stageHeightPx = 1080f,
            videoBoxWidthPx = 1920f,
            videoBoxHeightPx = 1080f
        )
        assertEquals(960, rect.left)
        assertEquals(540, rect.top)
        assertEquals(1920, rect.width)
        assertEquals(1080, rect.height)
    }

    @Test
    fun zoomedAndPannedRight_capturesExactLeftHalfOfNativeFrame() {
        // 2x zoom on 1000x1000 stage with panOffsetX = +500 shifts video right -> viewport shows left half [0..0.5]
        val rect = LosslessFrameExtractor.computeNativeCropRect(
            frameWidth = 2000,
            frameHeight = 2000,
            zoomScale = 2f,
            panOffsetX = 500f,
            panOffsetY = -500f,
            stageWidthPx = 1000f,
            stageHeightPx = 1000f,
            videoBoxWidthPx = 1000f,
            videoBoxHeightPx = 1000f
        )
        // Left half horizontally [0..1000], bottom half vertically [1000..2000]
        assertEquals(0, rect.left)
        assertEquals(1000, rect.width)
        assertEquals(1000, rect.top)
        assertEquals(1000, rect.height)
    }

    @Test
    fun portrait16by9VideoAt2xZoom_cropsWidthOnlyWhenHeightStillFitsStage() {
        // Stage 1080x2400, videoBox 1080x608 -> at 2x zoom scaled height = 1216 < 2400 -> full native height preserved!
        val rect = LosslessFrameExtractor.computeNativeCropRect(
            frameWidth = 3840,
            frameHeight = 2160,
            zoomScale = 2f,
            panOffsetX = 0f,
            panOffsetY = 0f,
            stageWidthPx = 1080f,
            stageHeightPx = 2400f,
            videoBoxWidthPx = 1080f,
            videoBoxHeightPx = 608f
        )
        assertEquals(960, rect.left)
        assertEquals(1920, rect.width)
        assertEquals(0, rect.top)
        assertEquals(2160, rect.height)
    }

    @Test
    fun buildPngFileName_sanitizesTitleAndEndsWithPng() {
        val name = LosslessFrameExtractor.buildPngFileName("My/Video: 4K*Test", 83_456L, 7)
        assertTrue(name.startsWith("AII_My_Video_4K_Test_"))
        assertTrue(name.endsWith("_1m23s456_7.png"))
    }
}
