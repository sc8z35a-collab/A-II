package com.aii.player.playback

import android.content.Context
import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import com.aii.player.data.model.AudioSignalPathState
import com.aii.player.data.model.PlaybackMode
import com.aii.player.verification.SystemAudioInspector
import com.aii.player.verification.UsbBitPerfectResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Shared real-time signal-path monitor capturing actual Media3 decoder, AudioTrack,
 * gain, playback parameters, real constructed AudioProcessor count, and OS output route.
 */
object AudioDiagnosticsMonitor {

    private val _signalPath = MutableStateFlow(AudioSignalPathState())
    val signalPath: StateFlow<AudioSignalPathState> = _signalPath.asStateFlow()

    fun recordAudioSinkBuilt(audioProcessorCount: Int) {
        _signalPath.update {
            it.copy(audioProcessorCount = audioProcessorCount)
        }
    }

    fun recordUsbBitPerfectResult(result: UsbBitPerfectResult) {
        _signalPath.update {
            it.copy(
                usbBitPerfectSupported = if (result.usbConnected) result.supported else null,
                usbBitPerfectApplied = if (result.usbConnected) result.applied else null
            )
        }
    }

    fun updateActiveSource(
        title: String,
        mode: PlaybackMode,
        sourceKindLabel: String
    ) {
        _signalPath.update {
            it.copy(
                activeTitle = title,
                activeMode = mode,
                sourceKindLabel = sourceKindLabel
            )
        }
    }

    fun refreshSystemOutput(context: Context) {
        val info = SystemAudioInspector.inspect(context)
        _signalPath.update {
            it.copy(
                outputDeviceName = info.deviceName,
                outputDeviceType = info.deviceTypeLabel,
                routingSourceLabel = info.routingSourceLabel,
                systemOutputSampleRateHz = info.systemOutputSampleRateHz,
                systemFramesPerBuffer = info.systemFramesPerBuffer,
                usbBitPerfectSupported = info.usbBitPerfectSupported,
                usbBitPerfectApplied = info.usbBitPerfectActive
            )
        }
    }

    @OptIn(UnstableApi::class)
    fun createAnalyticsListener(context: Context): AnalyticsListener = object : AnalyticsListener {

        override fun onIsPlayingChanged(
            eventTime: AnalyticsListener.EventTime,
            isPlaying: Boolean
        ) {
            refreshSystemOutput(context)
            _signalPath.update { it.copy(isPlaying = isPlaying) }
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            _signalPath.update {
                it.copy(decoderName = decoderName)
            }
        }

        override fun onAudioInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?
        ) {
            _signalPath.update {
                it.copy(
                    inputMimeType = format.sampleMimeType ?: format.containerMimeType ?: "-",
                    inputSampleRateHz = format.sampleRate.coerceAtLeast(0),
                    inputChannelCount = format.channelCount.coerceAtLeast(0),
                    inputPcmEncoding = formatPcmEncoding(format.pcmEncoding),
                    inputBitrateBps = format.bitrate.coerceAtLeast(0)
                )
            }
        }

        override fun onAudioTrackInitialized(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig
        ) {
            refreshSystemOutput(context)
            _signalPath.update {
                it.copy(
                    outputEncoding = audioTrackConfig.encoding,
                    outputChannelMask = audioTrackConfig.channelConfig,
                    audioTrackSampleRateHz = audioTrackConfig.sampleRate,
                    audioTrackEncoding = formatAndroidAudioEncoding(audioTrackConfig.encoding),
                    audioTrackChannelConfig = formatChannelConfig(audioTrackConfig.channelConfig),
                    audioTrackBufferSizeBytes = audioTrackConfig.bufferSize,
                    audioTrackOffload = audioTrackConfig.offload
                )
            }
        }

        override fun onAudioTrackReleased(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig
        ) {
            _signalPath.update {
                it.copy(audioTrackSampleRateHz = 0, outputEncoding = 0, outputChannelMask = 0,
                    audioTrackChannelConfig = "-", audioTrackEncoding = "-", audioTrackBufferSizeBytes = 0)
            }
        }

        override fun onAudioSessionIdChanged(
            eventTime: AnalyticsListener.EventTime,
            audioSessionId: Int
        ) {
            _signalPath.update { it.copy(audioSessionId = audioSessionId) }
        }

        override fun onVolumeChanged(
            eventTime: AnalyticsListener.EventTime,
            volume: Float
        ) {
            _signalPath.update { it.copy(playerVolumeGain = volume) }
        }

        override fun onPlaybackParametersChanged(
            eventTime: AnalyticsListener.EventTime,
            playbackParameters: PlaybackParameters
        ) {
            _signalPath.update {
                it.copy(
                    playbackSpeed = playbackParameters.speed,
                    playbackPitch = playbackParameters.pitch
                )
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun formatPcmEncoding(encoding: Int): String = when (encoding) {
        C.ENCODING_PCM_8BIT -> "PCM_8BIT"
        C.ENCODING_PCM_16BIT -> "PCM_16BIT"
        C.ENCODING_PCM_24BIT -> "PCM_24BIT_PACKED"
        C.ENCODING_PCM_24BIT_BIG_ENDIAN -> "PCM_24BIT_BE"
        C.ENCODING_PCM_32BIT -> "PCM_32BIT"
        C.ENCODING_PCM_32BIT_BIG_ENDIAN -> "PCM_32BIT_BE"
        C.ENCODING_PCM_FLOAT -> "PCM_FLOAT"
        Format.NO_VALUE -> "MediaCodec標準出力"
        else -> "ENCODING($encoding)"
    }

    private fun formatAndroidAudioEncoding(encoding: Int): String = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> "PCM_16BIT"
        AudioFormat.ENCODING_PCM_FLOAT -> "PCM_FLOAT"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "PCM_24BIT_PACKED"
        AudioFormat.ENCODING_PCM_32BIT -> "PCM_32BIT"
        AudioFormat.ENCODING_PCM_8BIT -> "PCM_8BIT"
        else -> "FORMAT($encoding)"
    }

    private fun formatChannelConfig(channelConfig: Int): String = when (channelConfig) {
        AudioFormat.CHANNEL_OUT_MONO -> "MONO (1ch)"
        AudioFormat.CHANNEL_OUT_STEREO -> "STEREO (2ch)"
        AudioFormat.CHANNEL_OUT_5POINT1 -> "5.1 (6ch)"
        AudioFormat.CHANNEL_OUT_7POINT1_SURROUND -> "7.1 (8ch)"
        else -> "MASK(0x${channelConfig.toString(16)})"
    }
}
