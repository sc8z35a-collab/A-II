package com.aii.player.playback

import android.content.Context
import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.aii.player.verification.SystemAudioInspector
import com.aii.player.verification.UsbBitPerfectResult

/**
 * Pass-through RenderersFactory designed to minimize app-side audio/video alteration:
 * - AudioProcessor chain = 0 processors (emptyArray())
 * - 16-bit PCM stays bit-exact ENCODING_PCM_16BIT;
 *   on Android 14+ USB DAC bit-perfect mode, preserves native 24-bit (ENCODING_PCM_24BIT_PACKED)
 *   and 32-bit integer (ENCODING_PCM_32BIT) encodings instead of forcing 32-bit float;
 *   on non-bit-perfect mixer output, enables high-resolution float output (~24-bit mantissa)
 *   to avoid down-quantization to 16-bit
 * - AudioOutput playback parameters pitch/speed stretching disabled
 * - Requests Android 14+ USB DAC MIXER_BEHAVIOR_BIT_PERFECT BEFORE AudioTrack creation
 *   and reports the actual application result to [AudioDiagnosticsMonitor]
 * - Platform MediaCodec hardware video decode directly to Surface
 */
@OptIn(UnstableApi::class)
class LosslessRenderersFactory(
    context: Context,
    private val customAudioOutputProvider: AudioOutputProvider? = null,
    private val reportToDiagnostics: Boolean = true
) : DefaultRenderersFactory(context) {

    @Volatile
    var lastBuiltAudioProcessorCount: Int = -1
        private set

    @Volatile
    var lastUsbBitPerfectResult: UsbBitPerfectResult? = null
        private set

    init {
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_OFF)
        setEnableDecoderFallback(true)
    }

    public override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        val processors = emptyArray<AudioProcessor>()
        lastBuiltAudioProcessorCount = processors.size
        if (reportToDiagnostics) {
            AudioDiagnosticsMonitor.recordAudioSinkBuilt(processors.size)
        }

        val builder = DefaultAudioSink.Builder(context)
            .setAudioProcessors(processors)
            .setEnableFloatOutput(true)
            .setEnableAudioOutputPlaybackParameters(false)
        if (customAudioOutputProvider != null) {
            builder.setAudioOutputProvider(customAudioOutputProvider)
        }
        val delegate = builder.build()
        return BitPerfectForwardingAudioSink(
            appContext = context.applicationContext,
            delegate = delegate,
            reportToDiagnostics = reportToDiagnostics,
            onUsbResult = { result -> lastUsbBitPerfectResult = result }
        )
    }

    /**
     * Configures Android 14+ USB DAC bit-perfect mixer attributes right BEFORE DefaultAudioSink
     * creates the underlying AudioTrack, preserving exact 16/24/32-bit integer PCM encodings
     * and recording the actual applied result.
     */
    private class BitPerfectForwardingAudioSink(
        private val appContext: Context,
        delegate: AudioSink,
        private val reportToDiagnostics: Boolean,
        private val onUsbResult: (UsbBitPerfectResult) -> Unit
    ) : ForwardingAudioSink(delegate) {

        override fun configure(config: AudioSink.AudioSinkConfig) {
            val format = config.format
            if (format.sampleRate > 0) {
                val targetEncoding = resolveNativeAndroidPcmEncoding(format.pcmEncoding)
                val channelMask = Util.getAudioTrackChannelConfig(format).coerceAtLeast(0)
                val result = SystemAudioInspector.tryConfigureUsbBitPerfect(
                    context = appContext,
                    sampleRateHz = format.sampleRate,
                    encoding = targetEncoding,
                    channelMask = channelMask
                )
                onUsbResult(result)
                if (reportToDiagnostics) {
                    AudioDiagnosticsMonitor.recordUsbBitPerfectResult(result)
                }
            }
            super.configure(config)
        }
    }

    companion object {
        const val ENFORCED_UNITY_GAIN: Float = 1.0f
        const val ENFORCED_SPEED: Float = 1.0f
        const val ENFORCED_PITCH: Float = 1.0f

        fun resolveNativeAndroidPcmEncoding(media3PcmEncoding: Int): Int = when (media3PcmEncoding) {
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> AudioFormat.ENCODING_PCM_32BIT
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> AudioFormat.ENCODING_PCM_24BIT_PACKED
            C.ENCODING_PCM_FLOAT -> AudioFormat.ENCODING_PCM_FLOAT
            C.ENCODING_PCM_8BIT -> AudioFormat.ENCODING_PCM_8BIT
            else -> AudioFormat.ENCODING_PCM_16BIT
        }

        /**
         * Pure music AudioAttributes with OS Spatializer virtualization explicitly disabled
         * so Android never applies HRTF / surround DSP over stereo or multichannel PCM.
         */
        val LOSSLESS_AUDIO_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setSpatializationBehavior(C.SPATIALIZATION_BEHAVIOR_NEVER)
            .build()

        /**
         * Enforces unconstrained full native resolution, frame rate, bitrate, channel count,
         * disabled offload DSP, unity gain (1.0f), and 1.0x pitch/speed on any Media3 Player.
         */
        fun applyUnconstrainedLosslessParameters(player: Player, unityVolume: Boolean = true) {
            if (unityVolume) {
                player.volume = ENFORCED_UNITY_GAIN
            }
            player.playbackParameters = PlaybackParameters(ENFORCED_SPEED, ENFORCED_PITCH)
            player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                .clearVideoSizeConstraints()
                .setMaxVideoFrameRate(Int.MAX_VALUE)
                .setMaxVideoBitrate(Int.MAX_VALUE)
                .setMaxAudioBitrate(Int.MAX_VALUE)
                .setMaxAudioChannelCount(Int.MAX_VALUE)
                .setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, true)
                .setForceHighestSupportedBitrate(true)
                .setAudioOffloadPreferences(TrackSelectionParameters.AudioOffloadPreferences.DEFAULT)
                .build()
        }
    }
}
