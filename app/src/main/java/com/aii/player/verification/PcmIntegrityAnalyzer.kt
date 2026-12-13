package com.aii.player.verification

import com.aii.player.data.model.PcmComparisonMetrics
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Computes rigorous numerical proof metrics comparing reference PCM against pipeline output PCM:
 * - Cryptographic SHA-256 hash equality
 * - Exact bit-level match percentage (via XOR + popcount)
 * - Maximum absolute sample error in LSB
 * - Normalized RMS error & Null-test residual in dBFS (-Infinity dBFS when bit-exact)
 * - Pearson correlation coefficient
 */
object PcmIntegrityAnalyzer {

    private const val FULL_SCALE_16BIT = 32768.0

    fun compare16BitLittleEndian(
        testLabel: String,
        sampleRateHz: Int,
        channelCount: Int,
        referencePcm: ByteArray,
        actualPcm: ByteArray
    ): PcmComparisonMetrics {
        val refSha = sha256Hex(referencePcm)
        val actSha = sha256Hex(actualPcm)
        val shaMatched = refSha == actSha

        val minBytes = minOf(referencePcm.size, actualPcm.size)
        val maxBytes = maxOf(referencePcm.size, actualPcm.size)
        val totalBits = maxBytes.toLong() * 8L
        var diffBits = (maxBytes - minBytes).toLong() * 8L

        for (i in 0 until minBytes) {
            val xor = (referencePcm[i].toInt() xor actualPcm[i].toInt()) and 0xFF
            if (xor != 0) {
                diffBits += Integer.bitCount(xor)
            }
        }
        val matchingBits = (totalBits - diffBits).coerceAtLeast(0L)
        val bitMatchPercent = if (totalBits > 0L) {
            (matchingBits.toDouble() / totalBits.toDouble()) * 100.0
        } else {
            0.0
        }

        val totalSamples = (maxBytes.toLong() + 1L) / 2L
        val comparableSamples = minBytes / 2

        val refBuf = ByteBuffer.wrap(referencePcm).order(ByteOrder.LITTLE_ENDIAN)
        val actBuf = ByteBuffer.wrap(actualPcm).order(ByteOrder.LITTLE_ENDIAN)

        var matchingSamples = 0L
        var maxAbsError = 0
        var sumSqDiff = 0.0

        var sumRef = 0.0
        var sumAct = 0.0
        var sumRefSq = 0.0
        var sumActSq = 0.0
        var sumRefAct = 0.0

        for (i in 0 until comparableSamples) {
            val r = refBuf.short.toInt()
            val a = actBuf.short.toInt()
            val diff = abs(r - a)
            if (diff == 0) {
                matchingSamples++
            }
            if (diff > maxAbsError) {
                maxAbsError = diff
            }
            val d = (r - a).toDouble()
            sumSqDiff += d * d

            val rd = r.toDouble()
            val ad = a.toDouble()
            sumRef += rd
            sumAct += ad
            sumRefSq += rd * rd
            sumActSq += ad * ad
            sumRefAct += rd * ad
        }

        // Account for any trailing length mismatch as maximum error
        if (referencePcm.size != actualPcm.size) {
            val extraSamples = totalSamples - comparableSamples
            if (extraSamples > 0) {
                maxAbsError = maxOf(maxAbsError, Short.MAX_VALUE.toInt())
                sumSqDiff += extraSamples.toDouble() * FULL_SCALE_16BIT * FULL_SCALE_16BIT
            }
        }

        val rmsErrorRaw = if (totalSamples > 0L) sqrt(sumSqDiff / totalSamples.toDouble()) else 0.0
        val rmsNormalized = rmsErrorRaw / FULL_SCALE_16BIT
        val nullResidualDbFs = if (rmsNormalized == 0.0) {
            Double.NEGATIVE_INFINITY
        } else {
            20.0 * log10(rmsNormalized)
        }

        val pearson = if (comparableSamples > 1) {
            val n = comparableSamples.toDouble()
            val numerator = n * sumRefAct - sumRef * sumAct
            val denomRef = n * sumRefSq - sumRef * sumRef
            val denomAct = n * sumActSq - sumAct * sumAct
            val denom = sqrt(denomRef.coerceAtLeast(0.0) * denomAct.coerceAtLeast(0.0))
            if (denom == 0.0) {
                if (maxAbsError == 0) 1.0 else 0.0
            } else {
                (numerator / denom).coerceIn(-1.0, 1.0)
            }
        } else {
            if (maxAbsError == 0) 1.0 else 0.0
        }

        val isBitExact = shaMatched && sampleRateHz > 0 && channelCount > 0 &&
            maxBytes % (channelCount * 2L) == 0L &&
            referencePcm.size == actualPcm.size &&
            maxAbsError == 0 &&
            matchingBits == totalBits &&
            totalSamples > 0L

        return PcmComparisonMetrics(
            testLabel = testLabel,
            sampleRateHz = sampleRateHz,
            channelCount = channelCount,
            bitDepth = 16,
            totalSamples = totalSamples,
            matchingSamples = matchingSamples,
            totalBits = totalBits,
            matchingBits = matchingBits,
            bitMatchPercent = bitMatchPercent,
            maxAbsErrorLsb = maxAbsError,
            rmsError = rmsNormalized,
            nullResidualDbFs = nullResidualDbFs,
            pearsonCorrelation = pearson,
            sourceSha256 = refSha,
            outputSha256 = actSha,
            sha256Matched = shaMatched,
            isBitExact = isBitExact
        )
    }

    /**
     * Creates a copy of [pcmBytes] with exactly 1 LSB altered in a single 16-bit sample.
     * Used as a negative control to prove the analyzer catches even the smallest possible alteration.
     */
    fun injectSingleLsbAlteration(pcmBytes: ByteArray, sampleIndex: Int = 100): ByteArray {
        val copy = pcmBytes.copyOf()
        require(sampleIndex in 0 until pcmBytes.size / 2) { "Invalid control sample index" }
        val byteOffset = sampleIndex * 2
        if (byteOffset + 1 < copy.size) {
            val buf = ByteBuffer.wrap(copy).order(ByteOrder.LITTLE_ENDIAN)
            val original = buf.getShort(byteOffset).toInt()
            val altered = if (original < Short.MAX_VALUE.toInt()) original + 1 else original - 1
            buf.putShort(byteOffset, altered.toShort())
        }
        return copy
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
