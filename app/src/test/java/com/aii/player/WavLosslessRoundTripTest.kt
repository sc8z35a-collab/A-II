package com.aii.player

import androidx.media3.common.PlaybackParameters
import androidx.test.core.app.ApplicationProvider
import com.aii.player.verification.PipelineVerifier
import com.aii.player.verification.WavGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * End-to-end verification executing the real production pipeline:
 *   Media3 WavExtractor -> LosslessRenderersFactory.buildAudioSink()
 *   -> DefaultAudioSink -> AudioOutput.write() capture sink
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class WavLosslessRoundTripTest {

    @Test
    fun realLosslessAudioSinkPipeline_is100PercentBitExact_for48kAnd44k1() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val report = PipelineVerifier.runFullVerificationSuite(context = context)

        println(report.toPlainTextReport())

        assertEquals(PipelineVerifier.VERIFIED_PATH_DESCRIPTION, report.verifiedPipelinePath)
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

    @Test
    fun realLosslessAudioSinkPipeline_detectsNonUnityVolumeAndNonDefaultSpeed() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vec = WavGenerator.generateMultiTone16BitStereo(sampleRateHz = 48_000, durationMs = 250)

        val attenuated = PipelineVerifier.runThroughRealLosslessAudioSink(
            context = context,
            wavBytes = vec.wavFileBytes,
            volumeOverride = 0.75f
        )
        assertEquals(0.75f, attenuated.measuredOutputVolume, 1e-6f)
        assertNotEquals(1.0f, attenuated.measuredOutputVolume, 1e-6f)

        val spedUp = PipelineVerifier.runThroughRealLosslessAudioSink(
            context = context,
            wavBytes = vec.wavFileBytes,
            playbackParametersOverride = PlaybackParameters(1.25f)
        )
        assertEquals(1.25f, spedUp.measuredPlaybackSpeed, 1e-6f)
        assertNotEquals(1.0f, spedUp.measuredPlaybackSpeed, 1e-6f)
    }

    @Test
    fun realLosslessAudioSink_provesRealSinkExecutionVia20msRampAndBitExactSteadyState() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val vec = WavGenerator.generateMultiTone16BitStereo(sampleRateHz = 48_000, durationMs = 250)
        val run = PipelineVerifier.runThroughRealLosslessAudioSink(context, vec.wavFileBytes)

        assertEquals(
            "DefaultAudioSink must preserve exact total PCM byte count",
            vec.rawPcmBytes.size,
            run.capturedPcmBytes.size
        )
        val rampBytes = PipelineVerifier.steadyStateByteOffset(48_000, 2)
        // First 20ms must show Media3 DefaultAudioSink.maybeRampUpVolume() activity (proving real sink ran)
        val rampDiffers = (0 until rampBytes).any { i -> vec.rawPcmBytes[i] != run.capturedPcmBytes[i] }
        assertTrue("Expected Media3 DefaultAudioSink 20ms startup ramp to be active", rampDiffers)

        // Every single byte after the 20ms startup ramp must be 100% bit-exact
        for (i in rampBytes until vec.rawPcmBytes.size) {
            assertEquals("Steady-state PCM byte mismatch at index $i", vec.rawPcmBytes[i], run.capturedPcmBytes[i])
        }
    }
}
