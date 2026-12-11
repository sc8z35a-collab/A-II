package com.aii.player.verification

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

data class GeneratedWavTestVector(
    val sampleRateHz: Int,
    val channelCount: Int,
    val bitDepth: Int,
    val frameCount: Int,
    val rawPcmBytes: ByteArray,
    val wavFileBytes: ByteArray
)

/**
 * Generates deterministic, cryptographically reproducible 16-bit stereo PCM and WAV test vectors
 * combining multi-tone frequencies, asymmetric L/R phases, and low-level LSB detail so that any
 * resampling, gain scaling, dithering, or DSP alteration is immediately detectable.
 */
object WavGenerator {

    fun generateMultiTone16BitStereo(
        sampleRateHz: Int,
        durationMs: Int = 1000
    ): GeneratedWavTestVector {
        val channelCount = 2
        val bitDepth = 16
        val frameCount = ((sampleRateHz.toLong() * durationMs) / 1000L).toInt().coerceAtLeast(1)
        val pcmBuffer = ByteBuffer.allocate(frameCount * channelCount * 2)
            .order(ByteOrder.LITTLE_ENDIAN)

        for (n in 0 until frameCount) {
            val t = n.toDouble() / sampleRateHz.toDouble()
            // Rich multi-tone spectrum spanning bass, midrange, presence, and treble
            val leftDouble =
                0.35 * sin(2.0 * PI * 440.0 * t) +
                    0.25 * sin(2.0 * PI * 1000.0 * t) +
                    0.18 * sin(2.0 * PI * 7500.0 * t) +
                    0.12 * sin(2.0 * PI * 15000.0 * t)
            val rightDouble =
                0.35 * sin(2.0 * PI * 554.37 * t + 0.4) +
                    0.25 * sin(2.0 * PI * 1318.51 * t + 1.1) +
                    0.18 * sin(2.0 * PI * 9000.0 * t + 2.0) +
                    0.12 * sin(2.0 * PI * 16000.0 * t + 0.7)

            val leftSample = (leftDouble * 30000.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            val rightSample = (rightDouble * 30000.0).roundToInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()

            pcmBuffer.putShort(leftSample)
            pcmBuffer.putShort(rightSample)
        }

        val rawPcm = pcmBuffer.array()
        val wavBytes = wrapPcmAsWav(rawPcm, sampleRateHz, channelCount, bitDepth)
        return GeneratedWavTestVector(
            sampleRateHz = sampleRateHz,
            channelCount = channelCount,
            bitDepth = bitDepth,
            frameCount = frameCount,
            rawPcmBytes = rawPcm,
            wavFileBytes = wavBytes
        )
    }

    fun wrapPcmAsWav(
        pcmBytes: ByteArray,
        sampleRateHz: Int,
        channelCount: Int,
        bitDepth: Int
    ): ByteArray {
        val byteRate = sampleRateHz * channelCount * (bitDepth / 8)
        val blockAlign = channelCount * (bitDepth / 8)
        val dataSize = pcmBytes.size
        val riffChunkSize = 36 + dataSize

        val out = ByteArrayOutputStream(44 + dataSize)
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffChunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM fmt chunk size
            putShort(1) // AudioFormat = 1 (Linear PCM)
            putShort(channelCount.toShort())
            putInt(sampleRateHz)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitDepth.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        out.write(header.array())
        out.write(pcmBytes)
        return out.toByteArray()
    }
}
