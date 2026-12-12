package com.aii.player.playback

import android.content.Context
import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.aii.player.verification.SystemAudioInspector

/**
 * Strict pass-through RenderersFactory guaranteeing zero app-side audio/video degradation:
 * - AudioProcessor chain = 0 processors (emptyArray())
 * - 16-bit PCM stays bit-exact ENCODING_PCM_16BIT (no float re-quantization);
 *   24-bit / 32-bit Hi-Res PCM uses lossless ENCODING_PCM_FLOAT (enableFloatOutput = true)
 *   so high-resolution bit depth is never truncated down to 16-bit
 * - AudioOutput playback parameters pitch/speed stretching disabled
 * - Requests Android 14+ USB DAC MIXER_BEHAVIOR_BIT_PERFECT BEFORE AudioTrack creation
 * - Platform MediaCodec hardware video decode directly to Surface (zero shaders/downscaling)
 */
@OptIn(UnstableApi::class)
class LosslessRenderersFactory(
    context: Context
) : DefaultRenderersFactory(context) {

    init {
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_OFF)
        setEnableDecoderFallback(true)
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        val delegate = DefaultAudioSink.Builder(context)
            .setAudioProcessors(emptyArray())
            .setEnableFloatOutput(true)
            .setEnableAudioOutputPlaybackParameters(false)
            .build()
        return BitPerfectForwardingAudioSink(context.applicationContext, delegate)
    }

    /**
     * Configures Android 14+ USB DAC bit-perfect mixer attributes right BEFORE DefaultAudioSink
     * creates the underlying AudioTrack so even the very first track gets bit-perfect routing.
     */
    private class BitPerfectForwardingAudioSink(
        private val appContext: Context,
        delegate: AudioSink
    ) : ForwardingAudioSink(delegate) {

        override fun configure(config: AudioSink.AudioSinkConfig) {
            val format = config.format
            if (format.sampleRate > 0) {
                val targetEncoding = when {
                    Util.isEncodingHighResolutionPcm(format.pcmEncoding) -> AudioFormat.ENCODING_PCM_FLOAT
                    format.pcmEncoding == C.ENCODING_PCM_8BIT -> AudioFormat.ENCODING_PCM_8BIT
                    else -> AudioFormat.ENCODING_PCM_16BIT
                }
                val channelMask = Util.getAudioTrackChannelConfig(format).coerceAtLeast(0)
                SystemAudioInspector.tryConfigureUsbBitPerfect(
                    context = appContext,
                    sampleRateHz = format.sampleRate,
                    encoding = targetEncoding,
                    channelMask = channelMask
                )
            }
            super.configure(config)
        }
    }

    companion object {
        const val CONFIGURED_AUDIO_PROCESSOR_COUNT: Int = 0
        const val ENFORCED_UNITY_GAIN: Float = 1.0f
        const val ENFORCED_SPEED: Float = 1.0f
        const val ENFORCED_PITCH: Float = 1.0f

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
         * Enforces 100% unconstrained full native resolution, frame rate, bitrate, channel count,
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
