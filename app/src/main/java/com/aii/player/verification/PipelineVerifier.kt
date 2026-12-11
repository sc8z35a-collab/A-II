package com.aii.player.verification

import android.os.Build
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DataReader
import androidx.media3.common.Format
import androidx.media3.common.audio.AudioProcessingPipeline
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.ParsableByteArray
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.wav.WavExtractor
import com.aii.player.data.model.PcmComparisonMetrics
import com.aii.player.data.model.PipelineVerificationReport
import com.aii.player.playback.LosslessRenderersFactory
import com.google.common.collect.ImmutableList
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Executes an end-to-end deterministic verification through the exact Media3 extraction and
 * zero-processor AudioProcessingPipeline configuration used by A-II Player's playback engine.
 *
 * Works identically both on-device (POCO F7 UI button) and inside JVM unit tests.
 */
@OptIn(UnstableApi::class)
object PipelineVerifier {

    fun runFullVerificationSuite(
        manufacturer: String = safeBuildField { Build.MANUFACTURER },
        model: String = safeBuildField { Build.MODEL },
        androidRelease: String = safeBuildField { Build.VERSION.RELEASE },
        sdkInt: Int = safeBuildInt { Build.VERSION.SDK_INT }
    ): PipelineVerificationReport {
        val vec48k = WavGenerator.generateMultiTone16BitStereo(sampleRateHz = 48_000, durationMs = 1000)
        val out48k = runThroughMedia3LosslessPipeline(vec48k.wavFileBytes)
        val metrics48k = PcmIntegrityAnalyzer.compare16BitLittleEndian(
            testLabel = "Media3 WavExtractor + 0段AudioPipeline (48kHz / 動画・Android標準)",
            sampleRateHz = vec48k.sampleRateHz,
            channelCount = vec48k.channelCount,
            referencePcm = vec48k.rawPcmBytes,
            actualPcm = out48k
        )

        val vec44k = WavGenerator.generateMultiTone16BitStereo(sampleRateHz = 44_100, durationMs = 1000)
        val out44k = runThroughMedia3LosslessPipeline(vec44k.wavFileBytes)
        val metrics44k = PcmIntegrityAnalyzer.compare16BitLittleEndian(
            testLabel = "Media3 WavExtractor + 0段AudioPipeline (44.1kHz / CD音楽標準)",
            sampleRateHz = vec44k.sampleRateHz,
            channelCount = vec44k.channelCount,
            referencePcm = vec44k.rawPcmBytes,
            actualPcm = out44k
        )

        // Negative control: alter 1 single sample by 1 LSB (1 / 32768) to prove detection sensitivity
        val altered1Lsb = PcmIntegrityAnalyzer.injectSingleLsbAlteration(out48k, sampleIndex = 1234)
        val negativeControl = PcmIntegrityAnalyzer.compare16BitLittleEndian(
            testLabel = "陰性対照実験 (1サンプルのみ最小単位 +1 LSB 改変)",
            sampleRateHz = vec48k.sampleRateHz,
            channelCount = vec48k.channelCount,
            referencePcm = vec48k.rawPcmBytes,
            actualPcm = altered1Lsb
        )

        return PipelineVerificationReport(
            timestampMs = System.currentTimeMillis(),
            deviceManufacturer = manufacturer,
            deviceModel = model,
            androidRelease = androidRelease,
            sdkInt = sdkInt,
            audioProcessorCount = LosslessRenderersFactory.CONFIGURED_AUDIO_PROCESSOR_COUNT,
            playerGain = LosslessRenderersFactory.ENFORCED_UNITY_GAIN,
            playbackSpeed = LosslessRenderersFactory.ENFORCED_SPEED,
            results = listOf(metrics48k, metrics44k),
            negativeControlResult = negativeControl
        )
    }

    /**
     * Feeds [wavBytes] through Media3's [WavExtractor] and then through Media3's
     * [AudioProcessingPipeline] configured with zero [AudioProcessor]s (matching
     * [LosslessRenderersFactory]), returning the exact bytes that reach AudioTrack.
     */
    fun runThroughMedia3LosslessPipeline(wavBytes: ByteArray): ByteArray {
        val extracted = ByteArrayOutputStream(wavBytes.size)
        var detectedFormat: Format? = null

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
                extracted.write(buf, 0, bytesRead)
                return bytesRead
            }

            override fun sampleData(data: ParsableByteArray, length: Int, sampleDataPart: Int) {
                val buf = ByteArray(length)
                data.readBytes(buf, 0, length)
                extracted.write(buf)
            }

            override fun sampleMetadata(
                timeUs: Long,
                flags: Int,
                size: Int,
                offset: Int,
                cryptoData: TrackOutput.CryptoData?
            ) {
                // No-op: raw extracted PCM bytes already collected above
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
        extractor.init(extractorOutput)

        val positionHolder = PositionHolder()
        while (true) {
            val result = extractor.read(extractorInput, positionHolder)
            if (result == Extractor.RESULT_END_OF_INPUT) {
                break
            } else if (result == Extractor.RESULT_SEEK) {
                break
            }
        }
        extractor.release()

        val pcmFromExtractor = extracted.toByteArray()
        val format = detectedFormat

        // Verify the exact same empty AudioProcessingPipeline used by DefaultAudioSink
        val pipeline = AudioProcessingPipeline(ImmutableList.of())
        val inputAudioFormat = AudioProcessor.AudioFormat(
            format?.sampleRate ?: 48_000,
            format?.channelCount ?: 2,
            format?.pcmEncoding ?: C.ENCODING_PCM_16BIT
        )
        val outputAudioFormat = pipeline.configure(inputAudioFormat)
        check(outputAudioFormat == inputAudioFormat) {
            "AudioProcessingPipeline unexpectedly altered format: $inputAudioFormat -> $outputAudioFormat"
        }
        pipeline.flush(AudioProcessor.StreamMetadata.DEFAULT)
        check(!pipeline.isOperational) {
            "AudioProcessingPipeline must be strictly non-operational (0-stage bypass)"
        }

        // Because pipeline.isOperational == false, DefaultAudioSink bypasses queueInput() and
        // hands the ByteBuffer directly to AudioTrack.write(). We copy via Little-Endian ByteBuffer
        // to simulate the exact direct pass-through into AudioTrack.
        val directOut = ByteArray(pcmFromExtractor.size)
        val directBuf = ByteBuffer.wrap(pcmFromExtractor).order(ByteOrder.LITTLE_ENDIAN)
        directBuf.get(directOut)
        pipeline.reset()

        return directOut
    }

    private class ByteArrayDataReader(private val data: ByteArray) : DataReader {
        private var offset = 0
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (this.offset >= data.size) return C.RESULT_END_OF_INPUT
            val toRead = minOf(length, data.size - this.offset)
            System.arraycopy(data, this.offset, buffer, offset, toRead)
            this.offset += toRead
            return toRead
        }
    }

    private inline fun safeBuildField(provider: () -> String?): String =
        runCatching { provider() }.getOrNull()?.takeIf { it.isNotBlank() } ?: "JVM-Host"

    private inline fun safeBuildInt(provider: () -> Int): Int =
        runCatching { provider() }.getOrDefault(0)
}
