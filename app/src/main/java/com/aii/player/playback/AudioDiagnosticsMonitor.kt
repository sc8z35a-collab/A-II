package com.aii.player.playback

import android.content.Context
import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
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
        val path = _signalPath.value
        val info = SystemAudioInspector.inspect(
            context, path.audioTrackSampleRateHz, path.outputEncoding, path.outputChannelMask
        )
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

    // Each player observes its own AudioTrack, including while warming up muted.
    // Only the selected player's measurements are published. Keep no player reference here.
    private var selectedToken: Any? = null

    @OptIn(UnstableApi::class)
    class PlayerMeasurements(
        private val context: Context,
        private val player: ExoPlayer,
        private val isShort: Boolean = false
    ) : AnalyticsListener {
        private val token = Any()
        private var active = false
        private val liveTracks = mutableListOf<AudioSink.AudioTrackConfig>()
        private var track: AudioSink.AudioTrackConfig? = null
        private var decoderName = "-"

        init {
            player.addAnalyticsListener(this)
        }

        fun activate() {
            active = true
            selectedToken = token
            publish()
            refreshSystemOutput(context)
        }

        fun deactivate() {
            active = false
            if (selectedToken !== token) return
            selectedToken = null
            _signalPath.update {
                AudioSignalPathState(audioProcessorCount = it.audioProcessorCount)
            }
        }

        fun release() {
            deactivate()
            player.removeAnalyticsListener(this)
        }

        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long
        ) {
            this.decoderName = decoderName
        }

        override fun onAudioDecoderReleased(eventTime: AnalyticsListener.EventTime, decoderName: String) {
            if (this.decoderName == decoderName) this.decoderName = "-"
        }

        override fun onAudioTrackInitialized(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig
        ) {
            liveTracks.add(audioTrackConfig)
            track = audioTrackConfig
        }

        override fun onAudioTrackReleased(
            eventTime: AnalyticsListener.EventTime,
            audioTrackConfig: AudioSink.AudioTrackConfig
        ) {
            // Media3 emits a new config object on asynchronous release. A replacement
            // track (even one with the same format) can already be in use by then.
            val retired = liveTracks.firstOrNull {
                it.encoding == audioTrackConfig.encoding && it.sampleRate == audioTrackConfig.sampleRate &&
                    it.channelConfig == audioTrackConfig.channelConfig && it.bufferSize == audioTrackConfig.bufferSize &&
                    it.offload == audioTrackConfig.offload && it.tunneling == audioTrackConfig.tunneling
            } ?: return
            liveTracks.remove(retired)
            if (track === retired) track = null
        }

        override fun onEvents(player: Player, events: AnalyticsListener.Events) {
            if (!active || !events.containsAny(
                    AnalyticsListener.EVENT_IS_PLAYING_CHANGED, AnalyticsListener.EVENT_AUDIO_TRACK_INITIALIZED,
                    AnalyticsListener.EVENT_AUDIO_TRACK_RELEASED, AnalyticsListener.EVENT_AUDIO_INPUT_FORMAT_CHANGED,
                    AnalyticsListener.EVENT_AUDIO_DECODER_INITIALIZED, AnalyticsListener.EVENT_AUDIO_DECODER_RELEASED,
                    AnalyticsListener.EVENT_AUDIO_SESSION_ID, AnalyticsListener.EVENT_VOLUME_CHANGED,
                    AnalyticsListener.EVENT_PLAYBACK_PARAMETERS_CHANGED, AnalyticsListener.EVENT_MEDIA_ITEM_TRANSITION,
                    AnalyticsListener.EVENT_TRACKS_CHANGED
                )
            ) return
            val playingChanged = events.contains(AnalyticsListener.EVENT_IS_PLAYING_CHANGED)
            if (playingChanged && player.isPlaying) selectedToken = token
            if (selectedToken !== token) return
            publish()
            if (playingChanged || events.contains(AnalyticsListener.EVENT_AUDIO_TRACK_INITIALIZED) ||
                events.contains(AnalyticsListener.EVENT_AUDIO_TRACK_RELEASED)
            ) refreshSystemOutput(context)
        }

        private fun publish() {
            val input = player.audioFormat
            val output = track
            val metadata = player.currentMediaItem?.mediaMetadata
            val mode = metadata?.extras?.getString(PlaybackService.EXTRA_MODE_META)
            val params = player.playbackParameters
            _signalPath.update {
                it.copy(
                    isPlaying = player.isPlaying,
                    activeTitle = metadata?.title?.toString() ?: it.activeTitle,
                    sourceKindLabel = if (isShort) "SHORT" else mode ?: it.sourceKindLabel,
                    activeMode = when {
                        isShort || mode == "VIDEO" -> PlaybackMode.VIDEO
                        mode == "AUDIO" -> PlaybackMode.AUDIO
                        else -> it.activeMode
                    },
                    decoderName = decoderName,
                    inputMimeType = input?.sampleMimeType ?: input?.containerMimeType ?: "-",
                    inputSampleRateHz = (input?.sampleRate ?: 0).coerceAtLeast(0),
                    inputChannelCount = (input?.channelCount ?: 0).coerceAtLeast(0),
                    inputPcmEncoding = input?.let { fmt -> formatPcmEncoding(fmt.pcmEncoding) } ?: "-",
                    inputBitrateBps = (input?.bitrate ?: 0).coerceAtLeast(0),
                    outputEncoding = output?.encoding ?: 0,
                    outputChannelMask = output?.channelConfig ?: 0,
                    audioTrackSampleRateHz = output?.sampleRate ?: 0,
                    audioTrackEncoding = output?.let { cfg -> formatAndroidAudioEncoding(cfg.encoding) } ?: "-",
                    audioTrackChannelConfig = output?.let { cfg -> formatChannelConfig(cfg.channelConfig) } ?: "-",
                    audioTrackBufferSizeBytes = output?.bufferSize ?: 0,
                    audioTrackOffload = output?.offload ?: false,
                    audioSessionId = player.audioSessionId,
                    playerVolumeGain = player.volume,
                    playbackSpeed = params.speed,
                    playbackPitch = params.pitch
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
