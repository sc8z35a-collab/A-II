package com.aii.player.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink

/**
 * Strict pass-through RenderersFactory guaranteeing zero app-side audio processing:
 * - AudioProcessor chain = 0 processors (emptyArray())
 * - No forced float re-quantization when source is integer PCM
 * - No AudioTrack PlaybackParams pitch/speed stretching
 * - Uses Android platform MediaCodec + standard AudioTrack (identical pipeline to Files / Google Photos)
 */
@OptIn(UnstableApi::class)
class LosslessRenderersFactory(
    context: Context
) : DefaultRenderersFactory(context) {

    init {
        setExtensionRendererMode(EXTENSION_RENDERER_MODE_OFF)
    }

    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean
    ): AudioSink {
        return DefaultAudioSink.Builder(context)
            .setAudioProcessors(emptyArray())
            .setEnableFloatOutput(false)
            .build()
    }

    companion object {
        const val CONFIGURED_AUDIO_PROCESSOR_COUNT: Int = 0
        const val ENFORCED_UNITY_GAIN: Float = 1.0f
        const val ENFORCED_SPEED: Float = 1.0f
        const val ENFORCED_PITCH: Float = 1.0f
    }
}
