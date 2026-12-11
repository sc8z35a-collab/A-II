package com.aii.player

import com.aii.player.playback.SyncPositionCalculator
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncPositionCalculatorTest {

    @Test
    fun zeroOffset_preservesExactTimestamp() {
        assertEquals(
            65_432L,
            SyncPositionCalculator.audioToVideoPositionMs(65_432L, 0L, 240_000L)
        )
        assertEquals(
            65_432L,
            SyncPositionCalculator.videoToAudioPositionMs(65_432L, 0L, 240_000L)
        )
    }

    @Test
    fun positiveVideoIntroOffset_roundTripsAccurately() {
        // Music video has a 5.5s cinematic intro before the track starts
        val offset = 5_500L
        val videoPos = SyncPositionCalculator.audioToVideoPositionMs(
            audioPositionMs = 30_000L,
            videoOffsetMs = offset,
            videoDurationMs = 260_000L
        )
        assertEquals(35_500L, videoPos)

        val backToAudio = SyncPositionCalculator.videoToAudioPositionMs(
            videoPositionMs = videoPos,
            videoOffsetMs = offset,
            audioDurationMs = 250_000L
        )
        assertEquals(30_000L, backToAudio)
    }

    @Test
    fun outOfRangeTimestamps_clampSafelyWithinBounds() {
        assertEquals(
            0L,
            SyncPositionCalculator.videoToAudioPositionMs(
                videoPositionMs = 2_000L,
                videoOffsetMs = 5_000L,
                audioDurationMs = 200_000L
            )
        )
        assertEquals(
            180_000L,
            SyncPositionCalculator.audioToVideoPositionMs(
                audioPositionMs = 179_000L,
                videoOffsetMs = 10_000L,
                videoDurationMs = 180_000L
            )
        )
    }
}
