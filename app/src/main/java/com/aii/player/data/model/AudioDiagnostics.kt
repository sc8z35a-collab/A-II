package com.aii.player.data.model

import androidx.compose.runtime.Immutable
import java.util.Locale

@Immutable
data class AudioSignalPathState(
    val isPlaying: Boolean = false,
    val activeTitle: String = "",
    val activeMode: PlaybackMode = PlaybackMode.AUDIO,
    val sourceKindLabel: String = "-",
    val decoderName: String = "-",
    val inputMimeType: String = "-",
    val inputSampleRateHz: Int = 0,
    val inputChannelCount: Int = 0,
    val inputPcmEncoding: String = "-",
    val inputBitrateBps: Int = 0,
    val audioTrackSampleRateHz: Int = 0,
    val outputChannelMask: Int = 0,
    val outputEncoding: Int = 0,
    val audioTrackChannelConfig: String = "-",
    val audioTrackEncoding: String = "-",
    val audioTrackBufferSizeBytes: Int = 0,
    val audioTrackOffload: Boolean = false,
    val audioSessionId: Int = 0,
    val playerVolumeGain: Float = 1.0f,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    /** Real measured AudioProcessor count reported by LosslessRenderersFactory (-1 until built). */
    val audioProcessorCount: Int = -1,
    val outputDeviceName: String = "-",
    val outputDeviceType: String = "-",
    val routingSourceLabel: String = "-",
    val systemOutputSampleRateHz: Int = 0,
    val systemFramesPerBuffer: Int = 0,
    val usbBitPerfectSupported: Boolean? = null,
    val usbBitPerfectApplied: Boolean? = null
) {
    val hasComparableFormats: Boolean
        get() = isPlaying && audioProcessorCount >= 0 &&
            inputSampleRateHz > 0 && audioTrackSampleRateHz > 0 &&
            inputChannelCount > 0 && outputChannelMask != 0 &&
            inputPcmEncoding.startsWith("PCM_") && audioTrackEncoding.startsWith("PCM_")

    // Format equality is necessary, but cannot prove bit-perfect output at the DAC.
    val isStrictPassthroughValid: Boolean
        get() = hasComparableFormats && !audioTrackOffload &&
            inputSampleRateHz == audioTrackSampleRateHz &&
            inputChannelCount == Integer.bitCount(outputChannelMask) &&
            inputPcmEncoding == audioTrackEncoding &&
            audioProcessorCount == 0 &&
            playerVolumeGain == 1.0f &&
            playbackSpeed == 1.0f &&
            playbackPitch == 1.0f
}

@Immutable
data class PcmComparisonMetrics(
    val testLabel: String,
    val sampleRateHz: Int,
    val channelCount: Int,
    val bitDepth: Int,
    val totalSamples: Long,
    val matchingSamples: Long,
    val totalBits: Long,
    val matchingBits: Long,
    val bitMatchPercent: Double,
    val maxAbsErrorLsb: Int,
    val rmsError: Double,
    val nullResidualDbFs: Double,
    val pearsonCorrelation: Double,
    val sourceSha256: String,
    val outputSha256: String,
    val sha256Matched: Boolean,
    val isBitExact: Boolean
) {
    fun formattedNullResidual(): String =
        if (nullResidualDbFs.isInfinite() && nullResidualDbFs < 0) {
            "−∞ dBFS"
        } else {
            String.format(Locale.ROOT, "%.2f dBFS", nullResidualDbFs)
        }
}

@Immutable
data class PipelineVerificationReport(
    val timestampMs: Long,
    val deviceManufacturer: String,
    val deviceModel: String,
    val androidRelease: String,
    val sdkInt: Int,
    val verifiedPipelinePath: String,
    val audioProcessorCount: Int,
    val playerGain: Float,
    val playbackSpeed: Float,
    val results: List<PcmComparisonMetrics>,
    val negativeControlResult: PcmComparisonMetrics
) {
    val allLosslessChecksPassed: Boolean
        get() = audioProcessorCount == 0 &&
            playerGain == 1.0f &&
            playbackSpeed == 1.0f &&
            results.isNotEmpty() &&
            results.all { it.isBitExact }

    val negativeControlDetectedAlteration: Boolean
        get() = !negativeControlResult.isBitExact &&
            negativeControlResult.totalSamples - negativeControlResult.matchingSamples == 1L &&
            negativeControlResult.maxAbsErrorLsb == 1 &&
            !negativeControlResult.sha256Matched

    fun toPlainTextReport(): String = buildString {
        appendLine("A-II Player | $deviceManufacturer $deviceModel | Android $androidRelease (API $sdkInt)")
        appendLine("Path=$verifiedPipelinePath")
        appendLine("AppDSP=$audioProcessorCount Gain=${String.format(Locale.ROOT, "%.4f", playerGain)} Speed=${String.format(Locale.ROOT, "%.2fx", playbackSpeed)}")
        for (r in results) {
            appendLine("${r.testLabel}: ${if (r.isBitExact) "PASS" else "FAIL"} | BitMatch=${String.format(Locale.ROOT, "%.6f%%", r.bitMatchPercent)} | MaxErr=${r.maxAbsErrorLsb}LSB | Null=${r.formattedNullResidual()} | r=${String.format(Locale.ROOT, "%.9f", r.pearsonCorrelation)} | SHA256=${if (r.sha256Matched) "MATCH" else "DIFF"}")
        }
        appendLine("${negativeControlResult.testLabel}: ${if (negativeControlDetectedAlteration) "PASS" else "FAIL"} | MaxErr=${negativeControlResult.maxAbsErrorLsb}LSB | Null=${negativeControlResult.formattedNullResidual()}")
    }
}
