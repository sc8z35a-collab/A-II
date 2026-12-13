package com.aii.player.playback

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import com.aii.player.verification.SystemAudioInspector
import com.aii.player.verification.UsbBitPerfectResult
import java.nio.ByteBuffer

/**
 * No app DSP. Media3 handles PCM16 and converts packed PCM24 to a numerically exact float.
 * For PCM32 LE, use native integer output on supporting Android 12+ routes. Android's
 * downstream mixer and the physical device may still change the signal.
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

        val output = PcmOutputProvider(
            customAudioOutputProvider ?: AudioTrackAudioOutputProvider.Builder(context).build()
        ) { config ->
            // A manual capture must never change the real DAC route.
            if (customAudioOutputProvider == null && reportToDiagnostics) {
                val result = SystemAudioInspector.tryConfigureUsbBitPerfect(
                    context.applicationContext, config.sampleRate, config.encoding, config.channelMask
                )
                lastUsbBitPerfectResult = result
                AudioDiagnosticsMonitor.recordUsbBitPerfectResult(result)
            }
        }
        val delegate = DefaultAudioSink.Builder(context)
            .setAudioProcessors(processors)
            .setEnableFloatOutput(true)
            .setEnableAudioOutputPlaybackParameters(false)
            .setAudioOutputProvider(output)
            .build()
        return IntegerPcmSink(delegate, output)
    }

    /**
     * Media3 1.11 converts every high-resolution integer input to float, losing eight
     * significant bits for PCM32. Its transparent 4-byte path only trims and copies
     * frames. Tag that path locally, restoring the native encoding before buffer sizing,
     * the volume ramp and AudioTrack creation. Never send integer data to a float track.
     */
    private object IntegerFrames

    private class PcmOutputProvider(
        delegate: AudioOutputProvider,
        val onOutput: (AudioOutputProvider.OutputConfig) -> Unit
    ) : ForwardingAudioOutputProvider(delegate) {
        private var activeConfig: AudioOutputProvider.OutputConfig? = null
        var audible = true
            set(value) {
                if (value && !field) activeConfig?.let(onOutput)
                field = value
            }
        var configuringInteger = false

        override fun getOutputConfig(config: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig {
            val format = config.format
            if (format.customData !== IntegerFrames) {
                check(!configuringInteger) { "PCM32 format marker lost" }
                return super.getOutputConfig(config)
            }
            check(format.pcmEncoding == C.ENCODING_PCM_FLOAT)
            val native = format.buildUpon().setCustomData(null).setPcmEncoding(C.ENCODING_PCM_32BIT).build()
            val requested = AudioOutputProvider.FormatConfig.Builder(native)
                .setAudioAttributes(config.audioAttributes)
                .setAudioSessionId(config.audioSessionId)
                .setPreferredDevice(config.preferredDevice)
                .setVirtualDeviceId(config.virtualDeviceId)
                .setEnableTunneling(config.enableTunneling)
                .setPreferredBufferSize(config.preferredBufferSize)
                .setEnableHighResolutionPcmOutput(true)
                .build()
            check(super.getFormatSupport(requested).supportLevel == AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY)
            return super.getOutputConfig(requested).also {
                check(it.encoding == C.ENCODING_PCM_32BIT && it.sampleRate == native.sampleRate)
            }
        }

        override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
            activeConfig = config
            if (audible) onOutput(config)
            return super.getAudioOutput(config)
        }
    }

    private class IntegerPcmSink(delegate: AudioSink, private var output: PcmOutputProvider) :
        ForwardingAudioSink(delegate) {
        private var pendingNative: AudioSink.AudioSinkConfig? = null

        override fun setAudioOutputProvider(audioOutputProvider: AudioOutputProvider) {
            output = PcmOutputProvider(audioOutputProvider, output.onOutput).also { it.audible = output.audible }
            super.setAudioOutputProvider(output)
        }

        override fun setVolume(volume: Float) {
            output.audible = volume > 0f
            super.setVolume(volume)
        }

        override fun getFormatSupport(format: Format): Int {
            if (canUseInteger(format)) return AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            return super.getFormatSupport(format)
        }

        private fun canUseInteger(format: Format) =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                format.sampleMimeType == MimeTypes.AUDIO_RAW && format.pcmEncoding == C.ENCODING_PCM_32BIT

        override fun configure(config: AudioSink.AudioSinkConfig) {
            pendingNative = null
            if (canUseInteger(config.format)) {
                val transport = config.format.buildUpon()
                    .setPcmEncoding(C.ENCODING_PCM_FLOAT)
                    .setCustomData(IntegerFrames)
                    .build()
                output.configuringInteger = true
                try {
                    super.configure(AudioSink.AudioSinkConfig.Builder(transport)
                        .setOutputChannelMapping(config.outputChannelMapping)
                        .setTimeline(config.timeline)
                        .setMediaPeriodId(config.mediaPeriodId)
                        .build())
                    pendingNative = config
                    return
                } catch (error: Exception) {
                    Log.w("AiiPcm", "Native PCM32 unavailable, using float conversion", error)
                } finally {
                    output.configuringInteger = false
                }
            }
            super.configure(config)
        }

        override fun handleBuffer(buffer: ByteBuffer, presentationTimeUs: Long, encodedAccessUnitCount: Int): Boolean {
            val position = buffer.position()
            return try {
                super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            } catch (error: AudioSink.InitializationException) {
                val original = pendingNative ?: throw error
                if (position != buffer.position()) throw error
                // Some devices advertise PCM32 but reject it at AudioTrack creation.
                pendingNative = null
                super.flush()
                super.configure(original)
                super.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
            }
        }

        override fun reset() {
            pendingNative = null
            super.reset()
        }
    }

    companion object {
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
