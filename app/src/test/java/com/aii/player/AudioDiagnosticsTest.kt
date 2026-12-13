package com.aii.player

import android.content.Context
import android.media.AudioFormat
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.test.core.app.ApplicationProvider
import com.aii.player.data.model.AudioSignalPathState
import com.aii.player.playback.AudioDiagnosticsMonitor
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class AudioDiagnosticsTest {
    private val matching = AudioSignalPathState(
        isPlaying = true, audioProcessorCount = 0, inputSampleRateHz = 44100, inputChannelCount = 2,
        inputPcmEncoding = "PCM_16BIT", audioTrackSampleRateHz = 44100, audioTrackEncoding = "PCM_16BIT",
        outputEncoding = AudioFormat.ENCODING_PCM_16BIT, outputChannelMask = AudioFormat.CHANNEL_OUT_STEREO
    )

    @Test fun unknownOrChangedFormatCannotPass() {
        assertTrue(matching.isStrictPassthroughValid)
        assertFalse(matching.copy(audioTrackSampleRateHz = 48000).isStrictPassthroughValid)
        assertFalse(matching.copy(outputChannelMask = AudioFormat.CHANNEL_OUT_MONO).isStrictPassthroughValid)
        assertFalse(matching.copy(audioTrackEncoding = "PCM_FLOAT").isStrictPassthroughValid)
        assertFalse(matching.copy(audioTrackOffload = true).isStrictPassthroughValid)
        assertFalse(matching.copy(playerVolumeGain = 0.75f).isStrictPassthroughValid)
        assertFalse(matching.copy(playbackSpeed = 1.25f).isStrictPassthroughValid)
        assertFalse(matching.copy(isPlaying = false).hasComparableFormats)
        assertFalse(matching.copy(inputPcmEncoding = "-").hasComparableFormats)
        assertFalse(matching.copy(audioProcessorCount = -1).hasComparableFormats)
    }

    @Test fun switchingPlayersNeverReusesAnotherPlayersOutput() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val playerA = ExoPlayer.Builder(context).build()
        val playerB = ExoPlayer.Builder(context).build()
        val a = AudioDiagnosticsMonitor.PlayerMeasurements(context, playerA)
        val b = AudioDiagnosticsMonitor.PlayerMeasurements(context, playerB)
        val signal = AudioDiagnosticsMonitor.signalPath
        val time = AnalyticsListener.EventTime(0, Timeline.EMPTY, 0, null, 0, Timeline.EMPTY, 0, null, 0, 0)
        fun output(hz: Int) = AudioSink.AudioTrackConfig(AudioFormat.ENCODING_PCM_16BIT,
            hz, AudioFormat.CHANNEL_OUT_STEREO, false, false, 4096)
        try {
            a.onAudioTrackInitialized(time, output(44100))
            a.activate()
            assertEquals(44100, signal.value.audioTrackSampleRateHz)
            b.activate()
            assertEquals(0, signal.value.audioTrackSampleRateHz)
            b.onAudioTrackInitialized(time, output(48000))
            b.onAudioTrackInitialized(time, output(48000))
            b.onAudioTrackReleased(time, output(48000))
            b.activate()
            a.deactivate()
            assertEquals(48000, signal.value.audioTrackSampleRateHz)
            b.onAudioTrackReleased(time, output(48000))
            b.activate()
            assertEquals(0, signal.value.audioTrackSampleRateHz)
            assertFalse(signal.value.hasComparableFormats)
        } finally {
            a.release()
            b.release()
            playerA.release()
            playerB.release()
        }
    }
}
