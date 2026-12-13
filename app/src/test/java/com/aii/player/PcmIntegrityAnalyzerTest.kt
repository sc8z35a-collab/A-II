package com.aii.player

import com.aii.player.verification.PcmIntegrityAnalyzer
import com.aii.player.verification.WavGenerator
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmIntegrityAnalyzerTest {

    @Test
    fun emptyOrIncompleteFramesNeverPass() {
        fun compare(a: ByteArray, b: ByteArray) =
            PcmIntegrityAnalyzer.compare16BitLittleEndian("boundary", 48000, 2, a, b)
        for (size in listOf(0, 1, 2, 3, 5)) {
            assertFalse(compare(ByteArray(size), ByteArray(size)).isBitExact)
        }
        val truncated = compare(ByteArray(4), ByteArray(5))
        assertFalse(truncated.isBitExact)
        assertEquals(3L, truncated.totalSamples)
        assertEquals(2L, truncated.matchingSamples)
        assertTrue(truncated.maxAbsErrorLsb > 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun missingControlSampleIsRejected() {
        PcmIntegrityAnalyzer.injectSingleLsbAlteration(ByteArray(8), sampleIndex = 4)
    }

    @Test
    fun identicalPcm_yieldsZeroErrorAndMinusInfinityDb() {
        val vector = WavGenerator.generateMultiTone16BitStereo(sampleRateHz = 48_000, durationMs = 200)
        val metrics = PcmIntegrityAnalyzer.compare16BitLittleEndian(
            testLabel = "identical",
            sampleRateHz = 48_000,
            channelCount = 2,
            referencePcm = vector.rawPcmBytes,
            actualPcm = vector.rawPcmBytes.copyOf()
        )

        assertTrue(metrics.isBitExact)
        assertTrue(metrics.sha256Matched)
        assertEquals(0, metrics.maxAbsErrorLsb)
        assertEquals(100.0, metrics.bitMatchPercent, 0.0)
        assertTrue(metrics.nullResidualDbFs.isInfinite() && metrics.nullResidualDbFs < 0)
        assertEquals(1.0, metrics.pearsonCorrelation, 1e-12)
    }

    @Test
    fun softwareVolumeScalingBy099_isImmediatelyDetectedAsLossy() {
        val vector = WavGenerator.generateMultiTone16BitStereo(sampleRateHz = 48_000, durationMs = 200)
        val src = ByteBuffer.wrap(vector.rawPcmBytes).order(ByteOrder.LITTLE_ENDIAN)
        val scaled = ByteBuffer.allocate(vector.rawPcmBytes.size).order(ByteOrder.LITTLE_ENDIAN)
        while (src.hasRemaining()) {
            val s = src.short.toInt()
            scaled.putShort((s * 0.99).roundToInt().toShort())
        }

        val metrics = PcmIntegrityAnalyzer.compare16BitLittleEndian(
            testLabel = "gain_0.99",
            sampleRateHz = 48_000,
            channelCount = 2,
            referencePcm = vector.rawPcmBytes,
            actualPcm = scaled.array()
        )

        assertFalse(metrics.isBitExact)
        assertFalse(metrics.sha256Matched)
        assertTrue(metrics.maxAbsErrorLsb > 100)
        assertTrue(metrics.nullResidualDbFs > -60.0)
    }

    @Test
    fun singleLsbModification_isDetectedWithExactErrorCount() {
        val vector = WavGenerator.generateMultiTone16BitStereo(sampleRateHz = 44_100, durationMs = 100)
        val altered = PcmIntegrityAnalyzer.injectSingleLsbAlteration(vector.rawPcmBytes, sampleIndex = 42)
        val metrics = PcmIntegrityAnalyzer.compare16BitLittleEndian(
            testLabel = "1lsb",
            sampleRateHz = 44_100,
            channelCount = 2,
            referencePcm = vector.rawPcmBytes,
            actualPcm = altered
        )

        assertFalse(metrics.isBitExact)
        assertFalse(metrics.sha256Matched)
        assertEquals(1, metrics.maxAbsErrorLsb)
        assertEquals(metrics.totalSamples - 1L, metrics.matchingSamples)
    }
}
