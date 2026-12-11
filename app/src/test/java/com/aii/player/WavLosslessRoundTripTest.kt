package com.aii.player

import com.aii.player.verification.PipelineVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Automated numerical proof executing the exact Media3 WavExtractor and 0-stage
 * AudioProcessingPipeline used by A-II Player's playback engine under Android 17 (API 37).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class WavLosslessRoundTripTest {

    @Test
    fun media3LosslessPipeline_is100PercentBitExact_for48kAnd44k1() {
        val report = PipelineVerifier.runFullVerificationSuite(
            manufacturer = "Xiaomi/POCO",
            model = "POCO F7 (Android 17 / API 37 Pipeline Proof)",
            androidRelease = "17",
            sdkInt = 37
        )

        println(report.toPlainTextReport())

        assertEquals(0, report.audioProcessorCount)
        assertEquals(1.0f, report.playerGain, 0.0f)
        assertEquals(1.0f, report.playbackSpeed, 0.0f)
        assertTrue("All lossless pipeline tests must be 100% bit-exact", report.allLosslessChecksPassed)

        for (result in report.results) {
            assertTrue("Expected SHA-256 match for ${result.testLabel}", result.sha256Matched)
            assertEquals("Expected 0 LSB max error", 0, result.maxAbsErrorLsb)
            assertEquals("Expected 100.0% bit match", 100.0, result.bitMatchPercent, 0.0)
            assertEquals("Expected matching bit count == total bit count", result.totalBits, result.matchingBits)
            assertEquals("Expected 0.0 RMS error", 0.0, result.rmsError, 0.0)
            assertTrue(
                "Expected -Infinity dBFS null residual",
                result.nullResidualDbFs.isInfinite() && result.nullResidualDbFs < 0
            )
            assertEquals("Expected Pearson correlation 1.0", 1.0, result.pearsonCorrelation, 1e-12)
            assertTrue("Expected isBitExact == true", result.isBitExact)
        }

        // Negative control must prove sensitivity to a single 1-LSB modification
        assertTrue(
            "Negative control must reliably detect 1-LSB alteration",
            report.negativeControlDetectedAlteration
        )
        assertFalse(report.negativeControlResult.isBitExact)
        assertEquals(1, report.negativeControlResult.maxAbsErrorLsb)
        assertTrue(report.negativeControlResult.nullResidualDbFs.isFinite())
    }
}
