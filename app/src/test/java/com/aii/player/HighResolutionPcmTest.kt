package com.aii.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import com.aii.player.playback.LosslessRenderersFactory
import androidx.test.core.app.ApplicationProvider
import com.aii.player.verification.PipelineVerifier
import com.aii.player.verification.WavGenerator
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class HighResolutionPcmTest {
    private fun verify(bits: Int) {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val rate = 96000
        val channels = 2
        val frames = rate/10
        val input = ByteArray(frames*channels*(bits/8))
        java.util.Random(1001L).nextBytes(input)
        val wave = WavGenerator.wrapPcmAsWav(input, rate, channels, bits)
        val sink = PipelineVerifier.runThroughRealLosslessAudioSink(ctx, wave)
        val pcm = sink.capturedPcmBytes
        val skipSamples = channels * rate * 20 / 1000
        val count = frames*channels - skipSamples
        assertEquals(rate, sink.configuredSampleRateHz)
        if (bits == 32) assertEquals(C.ENCODING_PCM_32BIT, sink.configuredEncoding)
        val source = ByteBuffer.wrap(input).order(ByteOrder.LITTLE_ENDIAN)
        val output = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        fun nextInt(b:ByteBuffer,depth:Int):Long {
            var value=0L
            repeat(depth/8) { i -> value = value or ((b.get().toLong() and 255L) shl (i*8)) }
            return (value shl (64-depth)) shr (64-depth)
        }
        var mismatched = 0
        var maxDelta = 0L
        for (idx in 0 until frames*channels) {
            val sample = nextInt(source,bits)
            val reconstructed = when(sink.configuredEncoding) {
                C.ENCODING_PCM_FLOAT -> (output.float.toDouble() * (1L shl (bits-1))).roundToLong()
                C.ENCODING_PCM_16BIT -> (nextInt(output,16) shl (bits-16))
                C.ENCODING_PCM_24BIT -> (nextInt(output,24) shl bits) shr 24
                C.ENCODING_PCM_32BIT -> (nextInt(output,32) shl bits) shr 32
                else -> throw AssertionError("Unexpected encoding")
            }
            if (idx>=skipSamples && sample != reconstructed) {
                mismatched++
                maxDelta = maxOf(maxDelta,abs(sample-reconstructed))
            }
        }

        assertEquals(0,output.remaining())
        assertEquals("$bits-bit, $count comparisons, worst error $maxDelta LSB", 0, mismatched)
    }
    @Test fun unsupportedNativePcm32UsesFloatConversion() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        var rejected = false
        var selected = C.ENCODING_INVALID
        val provider = object : ForwardingAudioOutputProvider(AudioTrackAudioOutputProvider.Builder(ctx).build()) {
            override fun getFormatSupport(config: AudioOutputProvider.FormatConfig): AudioOutputProvider.FormatSupport {
                if (config.format.pcmEncoding == C.ENCODING_PCM_32BIT) {
                    rejected = true
                    return AudioOutputProvider.FormatSupport.UNSUPPORTED
                }
                return super.getFormatSupport(config)
            }

            override fun getOutputConfig(config: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
                return super.getOutputConfig(config).also { selected = it.encoding }
            }
        }
        val sink = LosslessRenderersFactory(ctx, provider, reportToDiagnostics = false)
            .buildAudioSink(ctx, enableFloatOutput = true, enableAudioTrackPlaybackParams = false)
        try {
            val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_RAW)
                .setPcmEncoding(C.ENCODING_PCM_32BIT).setChannelCount(2).setSampleRate(96000).build()
            sink.configure(AudioSink.AudioSinkConfig.Builder(format).build())
            assertTrue(rejected)
            assertEquals(C.ENCODING_PCM_FLOAT, selected)
        } finally {
            sink.release()
        }
    }

    @Test fun pcm16() = verify(16)
    @Test fun pcm24() = verify(24)
    @Test fun pcm32() = verify(32)
}
