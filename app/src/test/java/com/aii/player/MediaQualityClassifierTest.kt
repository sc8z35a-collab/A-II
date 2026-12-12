package com.aii.player

import androidx.media3.common.C
import com.aii.player.data.model.MediaQualityClassifier
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaQualityClassifierTest {

    @Test
    fun isHiResResolution_detects2KAndAboveForLandscapeAndVerticalVideos() {
        // 2K / QHD / 4K (landscape & vertical) -> HI RES
        assertTrue(MediaQualityClassifier.isHiResResolution(2048, 1080))
        assertTrue(MediaQualityClassifier.isHiResResolution(2560, 1440))
        assertTrue(MediaQualityClassifier.isHiResResolution(1440, 2560))
        assertTrue(MediaQualityClassifier.isHiResResolution(3840, 2160))
        assertTrue(MediaQualityClassifier.isHiResResolution(2160, 3840))

        // 1080p / 720p / invalid -> NOT HI RES
        assertFalse(MediaQualityClassifier.isHiResResolution(1920, 1080))
        assertFalse(MediaQualityClassifier.isHiResResolution(1080, 1920))
        assertFalse(MediaQualityClassifier.isHiResResolution(1280, 720))
        assertFalse(MediaQualityClassifier.isHiResResolution(0, 0))
    }

    @Test
    fun isHiAudioBitrate_detects270kbpsAndAboveAndLosslessFallbacks() {
        // >= 270 kbps -> HI AUDIO
        assertTrue(MediaQualityClassifier.isHiAudioBitrate(270_000))
        assertTrue(MediaQualityClassifier.isHiAudioBitrate(320_000))
        assertTrue(MediaQualityClassifier.isHiAudioBitrate(0, averageBitrateBps = 275_000))
        assertTrue(MediaQualityClassifier.isHiAudioBitrate(0, peakBitrateBps = 280_000))

        // Lossless FLAC & raw 44.1kHz 16-bit stereo PCM (1411 kbps) when container omits bitrate
        assertTrue(MediaQualityClassifier.isHiAudioBitrate(-1, mimeType = "audio/flac"))
        assertTrue(
            MediaQualityClassifier.isHiAudioBitrate(
                bitrateBps = -1,
                mimeType = "audio/raw",
                sampleRateHz = 44_100,
                channelCount = 2,
                pcmEncoding = C.ENCODING_PCM_16BIT
            )
        )

        // < 270 kbps -> NOT HI AUDIO
        assertFalse(MediaQualityClassifier.isHiAudioBitrate(269_999))
        assertFalse(MediaQualityClassifier.isHiAudioBitrate(256_000))
        assertFalse(MediaQualityClassifier.isHiAudioBitrate(128_000))
        assertFalse(MediaQualityClassifier.isHiAudioBitrate(-1, mimeType = "audio/mp4a-latm"))
    }
}
