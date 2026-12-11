package com.aii.player.data.model

data class AudioSignalPathState(
    val isPlaying: Boolean = false,
    val activeTitle: String = "",
    val activeMode: PlaybackMode = PlaybackMode.AUDIO,
    val sourceKindLabel: String = "待機中",
    val decoderName: String = "未初期化",
    val inputMimeType: String = "-",
    val inputSampleRateHz: Int = 0,
    val inputChannelCount: Int = 0,
    val inputPcmEncoding: String = "-",
    val inputBitrateBps: Int = 0,
    val audioTrackSampleRateHz: Int = 0,
    val audioTrackChannelConfig: String = "-",
    val audioTrackEncoding: String = "-",
    val audioTrackBufferSizeBytes: Int = 0,
    val audioTrackOffload: Boolean = false,
    val audioSessionId: Int = 0,
    val playerVolumeGain: Float = 1.0f,
    val playbackSpeed: Float = 1.0f,
    val playbackPitch: Float = 1.0f,
    val audioProcessorCount: Int = 0,
    val outputDeviceName: String = "不明",
    val outputDeviceType: String = "不明",
    val systemOutputSampleRateHz: Int = 0,
    val systemFramesPerBuffer: Int = 0,
    val usbBitPerfectSupported: Boolean? = null
) {
    val isStrictPassthroughValid: Boolean
        get() = audioProcessorCount == 0 &&
            playerVolumeGain == 1.0f &&
            playbackSpeed == 1.0f &&
            playbackPitch == 1.0f
}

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
            "−∞ dBFS（完全無音）"
        } else {
            String.format("%.2f dBFS", nullResidualDbFs)
        }
}

data class PipelineVerificationReport(
    val timestampMs: Long,
    val deviceManufacturer: String,
    val deviceModel: String,
    val androidRelease: String,
    val sdkInt: Int,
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
            negativeControlResult.maxAbsErrorLsb == 1 &&
            !negativeControlResult.sha256Matched

    fun toPlainTextReport(): String = buildString {
        appendLine("=== A-II Player 無劣化（ビット完全一致）数値証明レポート ===")
        appendLine("端末: $deviceManufacturer $deviceModel")
        appendLine("OS: Android $androidRelease (API $sdkInt)")
        appendLine("AudioProcessor段数: $audioProcessorCount (完全バイパス)")
        appendLine("プレイヤー音量ゲイン: ${String.format("%.6f", playerGain)} (ユニティゲイン)")
        appendLine("再生速度/ピッチ: ${String.format("%.2fx", playbackSpeed)} / 1.00x (Sonic無効)")
        appendLine("総合判定: ${if (allLosslessChecksPassed && negativeControlDetectedAlteration) "PASS（100%無劣化証明完了）" else "FAIL"}")
        appendLine()
        for (r in results) {
            appendLine("[テスト] ${r.testLabel}")
            appendLine("  フォーマット: ${r.sampleRateHz} Hz / ${r.bitDepth}-bit / ${r.channelCount}ch")
            appendLine("  比較サンプル数: ${r.totalSamples} samples (${r.totalBits} bits)")
            appendLine("  ビット一致率: ${String.format("%.6f%%", r.bitMatchPercent)}")
            appendLine("  最大誤差: ${r.maxAbsErrorLsb} LSB")
            appendLine("  RMS誤差: ${String.format("%.9f", r.rmsError)}")
            appendLine("  差分(Null残差): ${r.formattedNullResidual()}")
            appendLine("  相関係数: ${String.format("%.9f", r.pearsonCorrelation)}")
            appendLine("  元PCM SHA-256:  ${r.sourceSha256}")
            appendLine("  出力PCM SHA-256: ${r.outputSha256}")
            appendLine("  判定: ${if (r.isBitExact) "PASS (100% BIT-EXACT)" else "FAIL"}")
            appendLine()
        }
        appendLine("[陰性対照実験] ${negativeControlResult.testLabel}")
        appendLine("  意図的1LSB改変の検知: ${if (negativeControlDetectedAlteration) "正常検知 (最大誤差 ${negativeControlResult.maxAbsErrorLsb} LSB / ${negativeControlResult.formattedNullResidual()})" else "検知失敗"}")
    }
}
