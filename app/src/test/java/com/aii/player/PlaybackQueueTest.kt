package com.aii.player

import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import com.aii.player.data.model.*
import com.aii.player.playback.PlaybackCoordinator
import com.google.common.util.concurrent.SettableFuture
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = AiiApplication::class)
class PlaybackQueueTest {
    private val coordinator = PlaybackCoordinator(ApplicationProvider.getApplicationContext<AiiApplication>())
    private val audio = AudioItem(1, "content://media/external/audio/media/1", "A", "", "", 60000, "audio/flac", 0)
    private val video = VideoItem(3, "content://media/external/video/media/3", "V", "v.mp4", 62000, "video/mp4", 0, 1280, 720)
    private val single = LibraryTrack("audio:1", "A", "", TrackKind.AUDIO_ONLY, audio, durationMs = 60000, dateAddedSec = 0)
    private val paired = single.copy(trackId = "pair:1", kind = TrackKind.PAIRED, videoItem = video, videoOffsetMs = 2000)
    private val second = single.copy(trackId = "audio:2", audioItem = audio.copy(id = 2, uriString = "content://media/external/audio/media/2"))
    private val audioUris = setOf(audio.uriString, second.audioItem!!.uriString)

    private fun beginWhileConnecting() {
        // Model a slow, still pending binder connection, then complete it through the real fallback.
        PlaybackCoordinator::class.java.getDeclaredField("controllerFuture").apply {
            isAccessible = true
            set(coordinator, SettableFuture.create<MediaController>())
        }
        coordinator.playQueue(listOf(paired, second), 0, PlaybackMode.VIDEO, startPositionMs = 8000)
        assertNull(coordinator.player.value)
    }

    private fun activateFallback() {
        PlaybackCoordinator::class.java.getDeclaredMethod("activateFallbackForPendingRequest").apply {
            isAccessible = true
            invoke(coordinator)
        }
    }

    @After fun release() = coordinator.release()

    @Test fun pauseAndSeekSurviveDelayedConnectionAndLossOfPairedVideo() {
        beginWhileConnecting()
        coordinator.pausePlayback()
        coordinator.seekTo(12_000)
        coordinator.syncMediaLibrary(listOf(single, second), audioUris, emptySet())
        activateFallback()
        val player = requireNotNull(coordinator.player.value)
        assertFalse(player.playWhenReady)
        assertEquals(10_000L, player.currentPosition)
        assertEquals(PlaybackMode.AUDIO, coordinator.currentMode.value)
        assertEquals(2, player.mediaItemCount)
        assertEquals(second.trackId, player.getMediaItemAt(1).mediaId)
    }

    @Test fun queueRebuildPreservesPausedPositionAndNextTrack() {
        beginWhileConnecting()
        coordinator.togglePlayPause()
        activateFallback()
        coordinator.syncMediaLibrary(listOf(single, second), audioUris, emptySet())
        val player = requireNotNull(coordinator.player.value)
        assertFalse(player.playWhenReady)
        assertEquals(6000L, player.currentPosition)
        assertEquals(2, player.mediaItemCount)
        assertEquals(single.trackId, player.currentMediaItem?.mediaId)
        assertEquals(second.trackId, coordinator.nextTrack.value?.trackId)
    }

    @Test fun revokedAccessCancelsPendingPlayback() {
        beginWhileConnecting()
        coordinator.syncMediaLibrary(emptyList(), emptySet(), emptySet())
        activateFallback()
        assertNull(coordinator.currentTrack.value)
        assertNull(coordinator.player.value)
        assertNull(coordinator.nextTrack.value)
    }
}
