package com.aii.player.verification

import android.content.Context
import android.media.AudioDeviceInfo
import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.wav.WavExtractor
import com.aii.player.data.model.PipelineVerificationReport
import com.aii.player.playback.LosslessRenderersFactory
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Executes an actual end-to-end verification through:
 *   Media3 WavExtractor -> app's real LosslessRenderersFactory.buildAudioSink()
 *   -> real DefaultAudioSink (including its internal AudioProcessingPipeline)
 *   -> AudioOutput.write() capture sink
 *
 * Unlike a mock ByteBuffer copy, every extracted PCM sample, volume gain, playback speed,
 * and configured AudioProcessor chain passes through the real production LosslessRenderersFactory
 * and DefaultAudioSink classes, so any accidental DSP, gain scaling, or resampling fails the check.
 */
@OptIn(UnstableApi::class)
object PipelineVerifier {

    /**
     * Media3 DefaultAudioSink.maybeRampUpVolume() unconditionally applies a 20ms linear volume
     * ramp on initial PCM frames (0 ..< durationUsToSampleCount(20ms, sampleRate)) to avoid
     * speaker pop/click on start/seek. Frames at or after this boundary must be 100% bit-exact.
     */
    const val MEDIA3_STARTUP_RAMP_MS: Long = 20L

    const val VERIFIED_PATH_DESCRIPTION =
        "WavExtractor -> LosslessRenderersFactory -> DefaultAudioSink -> AudioOutput.write() （先頭20msのフェードインを除く。OSとDACは対象外）"

    fun steadyStateByteOffset(sampleRateHz: Int, channelCount: Int, bytesPerSample: Int = 2): Int {
        val rampFrames = Util.durationUsToSampleCount(Util.msToUs(MEDIA3_STARTUP_RAMP_MS), sampleRateHz).toInt()
        return rampFrames * channelCount * bytesPerSample
    }

    data class RealSinkRunResult(
        val capturedPcmBytes: ByteArray,
        val measuredAudioProcessorCount: Int,
        val measuredOutputVolume: Float,
        val measuredPlaybackSpeed: Float,
        val configuredSampleRateHz: Int,
        val configuredEncoding: Int,
        val configuredChannelCount: Int
    )

    private fun RealSinkRunResult.checkStereo16BitOutput(rateHz: Int) {
        check(configuredSampleRateHz == rateHz && configuredEncoding == C.ENCODING_PCM_16BIT &&
            configuredChannelCount == 2) { "Unexpected output format during PCM verification" }
    }

    fun runFullVerificationSuite(
        context: Context,
        manufacturer: String = safeBuildField { Build.MANUFACTURER },
        model: String = safeBuildField { Build.MODEL },
        androidRelease: String = safeBuildField { Build.VERSION.RELEASE },
        sdkInt: Int = safeBuildInt { Build.VERSION.SDK_INT }
    ): PipelineVerificationReport {
        val appContext = context.applicationContext

        val vec48k = WavGenerator.generateMultiTone16BitStereo(sampleRateHz = 48_000, durationMs = 1000)
        val run48k = runThroughRealLosslessAudioSink(appContext, vec48k.wavFileBytes)
        run48k.checkStereo16BitOutput(vec48k.sampleRateHz)
        val (refSteady48k, actSteady48k) = extractSteadyStatePair(
            referencePcm = vec48k.rawPcmBytes,
            actualPcm = run48k.capturedPcmBytes,
            sampleRateHz = vec48k.sampleRateHz,
            channelCount = vec48k.channelCount
        )
        val metrics48k = PcmIntegrityAnalyzer.compare16BitLittleEndian(
            testLabel = "48kHz / 16-bit / 2ch (>=20ms)",
            sampleRateHz = run48k.configuredSampleRateHz,
            channelCount = vec48k.channelCount,
            referencePcm = refSteady48k,
            actualPcm = actSteady48k
        )

        val vec44k = WavGenerator.generateMultiTone16BitStereo(sampleRateHz = 44_100, durationMs = 1000)
        val run44k = runThroughRealLosslessAudioSink(appContext, vec44k.wavFileBytes)
        run44k.checkStereo16BitOutput(vec44k.sampleRateHz)
        val (refSteady44k, actSteady44k) = extractSteadyStatePair(
            referencePcm = vec44k.rawPcmBytes,
            actualPcm = run44k.capturedPcmBytes,
            sampleRateHz = vec44k.sampleRateHz,
            channelCount = vec44k.channelCount
        )
        val metrics44k = PcmIntegrityAnalyzer.compare16BitLittleEndian(
            testLabel = "44.1kHz / 16-bit / 2ch (>=20ms)",
            sampleRateHz = run44k.configuredSampleRateHz,
            channelCount = vec44k.channelCount,
            referencePcm = refSteady44k,
            actualPcm = actSteady44k
        )

        val altered1Lsb = PcmIntegrityAnalyzer.injectSingleLsbAlteration(
            refSteady48k,
            sampleIndex = 1234
        )
        val negativeControl = PcmIntegrityAnalyzer.compare16BitLittleEndian(
            testLabel = "+1 LSB Control",
            sampleRateHz = vec48k.sampleRateHz,
            channelCount = vec48k.channelCount,
            referencePcm = refSteady48k,
            actualPcm = altered1Lsb
        )

        // Report a deviation from either run, even when one is above unity and the other below.
        val runs = listOf(run48k, run44k)
        val measuredProcessorCount = runs.firstOrNull { it.measuredAudioProcessorCount != 0 }
            ?.measuredAudioProcessorCount ?: 0
        val measuredGain = runs.firstOrNull { it.measuredOutputVolume != 1f }?.measuredOutputVolume ?: 1f
        val measuredSpeed = runs.firstOrNull { it.measuredPlaybackSpeed != 1f }?.measuredPlaybackSpeed ?: 1f

        return PipelineVerificationReport(
            timestampMs = System.currentTimeMillis(),
            deviceManufacturer = manufacturer,
            deviceModel = model,
            androidRelease = androidRelease,
            sdkInt = sdkInt,
            verifiedPipelinePath = VERIFIED_PATH_DESCRIPTION,
            audioProcessorCount = measuredProcessorCount,
            playerGain = measuredGain,
            playbackSpeed = measuredSpeed,
            results = listOf(metrics48k, metrics44k),
            negativeControlResult = negativeControl
        )
    }

    private fun extractSteadyStatePair(
        referencePcm: ByteArray,
        actualPcm: ByteArray,
        sampleRateHz: Int,
        channelCount: Int
    ): Pair<ByteArray, ByteArray> {
        val offset = steadyStateByteOffset(sampleRateHz, channelCount)
        if (referencePcm.size != actualPcm.size || referencePcm.size <= offset) {
            // Preserve length mismatch so PcmIntegrityAnalyzer fails loudly
            return referencePcm to actualPcm
        }
        return referencePcm.copyOfRange(offset, referencePcm.size) to
            actualPcm.copyOfRange(offset, actualPcm.size)
    }

    /**
     * Extracts compressed/PCM chunks from [wavBytes] using Media3's [WavExtractor], constructs the
     * real production [AudioSink] via [LosslessRenderersFactory], feeds every PCM chunk into
     * [AudioSink.handleBuffer], and captures the exact bytes & parameters delivered to
     * [AudioOutput.write] at the AudioTrack boundary.
     */
    fun runThroughRealLosslessAudioSink(
        context: Context,
        wavBytes: ByteArray,
        volumeOverride: Float = LosslessRenderersFactory.ENFORCED_UNITY_GAIN,
        playbackParametersOverride: PlaybackParameters = PlaybackParameters.DEFAULT
    ): RealSinkRunResult {
        val extractedChunks = ArrayList<Pair<ByteArray, Long>>()
        var detectedFormat: Format? = null
        val pendingSampleBytes = ByteArrayOutputStream()

        val trackOutput = object : TrackOutput {
            override fun format(format: Format) {
                detectedFormat = format
            }

            override fun sampleData(
                input: DataReader,
                length: Int,
                allowEndOfInput: Boolean,
                sampleDataPart: Int
            ): Int {
                val buf = ByteArray(length)
                val bytesRead = input.read(buf, 0, length)
                if (bytesRead == C.RESULT_END_OF_INPUT) {
                    if (allowEndOfInput) return C.RESULT_END_OF_INPUT
                    throw java.io.EOFException()
                }
                pendingSampleBytes.write(buf, 0, bytesRead)
                return bytesRead
            }

            override fun sampleData(data: androidx.media3.common.util.ParsableByteArray, length: Int, sampleDataPart: Int) {
                val buf = ByteArray(length)
                data.readBytes(buf, 0, length)
                pendingSampleBytes.write(buf)
            }

            override fun sampleMetadata(
                timeUs: Long,
                flags: Int,
                size: Int,
                offset: Int,
                cryptoData: TrackOutput.CryptoData?
            ) {
                val all = pendingSampleBytes.toByteArray()
                pendingSampleBytes.reset()
                // TrackOutput may already contain the beginning of the following sample.
                check(size >= 0 && offset >= 0 && size == all.size - offset) { "Incomplete WAV sample" }
                if (size > 0) extractedChunks.add((if (offset == 0) all else all.copyOf(size)) to timeUs)
                if (offset > 0) pendingSampleBytes.write(all, size, offset)
            }
        }

        val extractorOutput = object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput = trackOutput
            override fun endTracks() = Unit
            override fun seekMap(seekMap: SeekMap) = Unit
        }

        val byteArrayReader = ByteArrayDataReader(wavBytes)
        val extractorInput = DefaultExtractorInput(
            byteArrayReader,
            /* position = */ 0L,
            /* length = */ wavBytes.size.toLong()
        )
        val extractor = WavExtractor()
        try {
            extractor.init(extractorOutput)
            val positionHolder = PositionHolder()
            while (true) {
                val result = extractor.read(extractorInput, positionHolder)
                if (result == Extractor.RESULT_END_OF_INPUT) break
                check(result == Extractor.RESULT_CONTINUE) { "Unexpected seek during WAV verification" }
            }
            check(pendingSampleBytes.size() == 0 && extractedChunks.isNotEmpty()) { "Incomplete WAV stream" }
        } finally {
            extractor.release()
        }

        val format = requireNotNull(detectedFormat) { "WavExtractor did not emit an audio Format" }
        val captureProvider = CapturingAudioOutputProvider()
        val factory = LosslessRenderersFactory(
            context = context.applicationContext,
            customAudioOutputProvider = captureProvider,
            reportToDiagnostics = false
        )
        val audioSink = factory.buildAudioSink(
            context = context.applicationContext,
            enableFloatOutput = true,
            enableAudioTrackPlaybackParams = false
        )

        try {
            audioSink.setAudioAttributes(LosslessRenderersFactory.LOSSLESS_AUDIO_ATTRIBUTES)
            audioSink.setVolume(volumeOverride)
            audioSink.setPlaybackParameters(playbackParametersOverride)
            audioSink.configure(AudioSink.AudioSinkConfig.Builder(format).build())
            audioSink.play()

            for ((chunkBytes, ptsUs) in extractedChunks) {
                val directBuffer = ByteBuffer.allocateDirect(chunkBytes.size)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .apply {
                        put(chunkBytes)
                        flip()
                    }
                var guard = 0
                while (directBuffer.hasRemaining() && guard < 10_000) {
                    audioSink.handleBuffer(directBuffer, ptsUs, /* encodedAccessUnitCount = */ 1)
                    guard++
                }
                check(!directBuffer.hasRemaining()) { "PCM sink stopped accepting input" }
            }

            audioSink.playToEndOfStream()
            // Drain any remaining buffered output through the real sink
            var drainGuard = 0
            while (!audioSink.isEnded && drainGuard < 1_000) {
                audioSink.playToEndOfStream()
                drainGuard++
            }
            check(audioSink.isEnded) { "PCM sink did not finish draining" }
            val capturedOutput = checkNotNull(captureProvider.lastOutput)
            val config = checkNotNull(captureProvider.lastOutputConfig)
            return RealSinkRunResult(
                capturedPcmBytes = capturedOutput.capturedBytes(),
                measuredAudioProcessorCount = factory.lastBuiltAudioProcessorCount,
                measuredOutputVolume = capturedOutput.lastVolume,
                measuredPlaybackSpeed = audioSink.playbackParameters.speed,
                configuredSampleRateHz = config.sampleRate,
                configuredEncoding = config.encoding,
                configuredChannelCount = Integer.bitCount(config.channelMask)
            )
        } finally {
            runCatching { audioSink.reset() }
            audioSink.release()
        }
    }

    /**
     * Real Media3 [AudioOutputProvider] installed into the production [DefaultAudioSink] during
     * verification so we capture the exact bytes and volume/parameter state reaching AudioTrack.
     */
    private class CapturingAudioOutputProvider : AudioOutputProvider {
        var lastOutputConfig: AudioOutputProvider.OutputConfig? = null
            private set
        var lastOutput: CapturingAudioOutput? = null
            private set

        override fun getFormatSupport(
            formatConfig: AudioOutputProvider.FormatConfig
        ): AudioOutputProvider.FormatSupport {
            val isPcm = Util.isEncodingLinearPcm(formatConfig.format.pcmEncoding)
            return AudioOutputProvider.FormatSupport.Builder()
                .setFormatSupportLevel(
                    if (isPcm) AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY
                    else AudioOutputProvider.FORMAT_UNSUPPORTED
                )
                .build()
        }

        override fun getOutputConfig(
            formatConfig: AudioOutputProvider.FormatConfig
        ): AudioOutputProvider.OutputConfig {
            val fmt = formatConfig.format
            val channelMask = Util.getAudioTrackChannelConfig(fmt)
            val pcmFrameSize = Util.getPcmFrameSize(fmt.pcmEncoding, fmt.channelCount).coerceAtLeast(2)
            val bufferSize = (fmt.sampleRate / 10).coerceAtLeast(1024) * pcmFrameSize
            val config = AudioOutputProvider.OutputConfig.Builder()
                .setEncoding(fmt.pcmEncoding)
                .setSampleRate(fmt.sampleRate)
                .setChannelMask(channelMask)
                .setBufferSize(bufferSize)
                .setAudioAttributes(formatConfig.audioAttributes)
                .setAudioSessionId(formatConfig.audioSessionId)
                .setVirtualDeviceId(formatConfig.virtualDeviceId)
                .setIsTunneling(false)
                .setIsOffload(false)
                .setUsePlaybackParameters(false)
                .setUseOffloadGapless(false)
                .build()
            lastOutputConfig = config
            return config
        }

        override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
            val out = CapturingAudioOutput(config)
            lastOutput = out
            return out
        }

        override fun addListener(listener: AudioOutputProvider.Listener) = Unit
        override fun removeListener(listener: AudioOutputProvider.Listener) = Unit
        override fun release() = Unit
    }

    private class CapturingAudioOutput(
        private val config: AudioOutputProvider.OutputConfig
    ) : AudioOutput {
        private val captured = ByteArrayOutputStream()
        private val bytesPerFrame: Int = run {
            val ch = Integer.bitCount(config.channelMask).coerceAtLeast(1)
            Util.getPcmFrameSize(config.encoding, ch).coerceAtLeast(2)
        }
        private var writtenFrames: Long = 0L
        var lastVolume: Float = 1.0f
            private set
        private var currentParams: PlaybackParameters = PlaybackParameters.DEFAULT

        fun capturedBytes(): ByteArray = captured.toByteArray()

        override fun play() = Unit
        override fun pause() = Unit

        override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
            val remaining = buffer.remaining()
            if (remaining > 0) {
                val bytes = ByteArray(remaining)
                buffer.get(bytes)
                captured.write(bytes)
                writtenFrames += (remaining / bytesPerFrame).toLong()
            }
            return true
        }

        override fun flush() = Unit
        override fun stop() = Unit
        override fun release() = Unit

        override fun setVolume(volume: Float) {
            lastVolume = volume
        }

        override fun isOffloadedPlayback(): Boolean = false
        override fun getAudioSessionId(): Int = config.audioSessionId
        override fun getSampleRate(): Int = config.sampleRate
        override fun getBufferSizeInFrames(): Long = (config.bufferSize / bytesPerFrame).toLong().coerceAtLeast(1L)
        override fun getPositionUs(): Long =
            if (config.sampleRate > 0) (writtenFrames * C.MICROS_PER_SECOND) / config.sampleRate else 0L

        override fun getPlaybackParameters(): PlaybackParameters = currentParams
        override fun isStalled(): Boolean = false
        override fun addListener(listener: AudioOutput.Listener) = Unit
        override fun removeListener(listener: AudioOutput.Listener) = Unit
        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
            currentParams = playbackParameters
        }
        override fun setOffloadDelayPadding(encoderDelay: Int, encoderPadding: Int) = Unit
        override fun setOffloadEndOfStream() = Unit
        override fun attachAuxEffect(effectId: Int) = Unit
        override fun setAuxEffectSendLevel(level: Float) = Unit
        override fun setPreferredDevice(audioDeviceInfo: AudioDeviceInfo?) = Unit
    }

    private class ByteArrayDataReader(private val data: ByteArray) : DataReader {
        private var offset = 0
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (this.offset >= data.size) return C.RESULT_END_OF_INPUT
            val toRead = minOf(length, data.size - this.offset)
            System.arraycopy(data, this.offset, buffer, offset, toRead)
            this.offset += toRead
            return toRead
        }
    }

    private inline fun safeBuildField(provider: () -> String?): String =
        runCatching { provider() }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Unknown"

    private inline fun safeBuildInt(provider: () -> Int): Int =
        runCatching { provider() }.getOrDefault(0)
}
