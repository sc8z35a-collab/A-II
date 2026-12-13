package com.aii.player

import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.aii.player.data.model.VideoItem
import com.aii.player.playback.ShortsPlayerPool
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = AiiApplication::class)
class ShortsAudioFocusTest {
    private val app = ApplicationProvider.getApplicationContext<AiiApplication>()
    private val audio = Shadows.shadowOf(app.getSystemService(AudioManager::class.java)!!)
    private val pool = ShortsPlayerPool(app)
    private val feed = listOf(
        VideoItem(1L, "content://media/external/video/media/1", "Short", "s.mp4",
            10_000L, "video/mp4", 1L, 720, 1280)
    )

    @After fun tearDown() = pool.releaseAll()

    @Test fun deniedFocusRequiresExplicitRetry() {
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        pool.syncWindow(feed, 0)
        assertFalse(pool.isActivePlaying.value)
        assertTrue(pool.isUserPaused.value)
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        pool.syncWindow(feed, 0, resetUserPaused = false)
        assertFalse(pool.isActivePlaying.value)
        pool.togglePlayPause()
        assertTrue(pool.isActivePlaying.value)
    }

    @Test fun interruptedRefreshWaitsForFocusAndHonorsManualPause() {
        pool.syncWindow(feed, 0)
        val request = audio.lastAudioFocusRequest
        assertTrue(pool.isActivePlaying.value)
        request.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
        pool.syncWindow(feed, 0, resetUserPaused = false)
        assertSame(request, audio.lastAudioFocusRequest)
        assertFalse(pool.isActivePlaying.value)
        pool.togglePlayPause()
        request.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertTrue(pool.isUserPaused.value)
        assertFalse(pool.isActivePlaying.value)
    }

    @Test fun backgroundRefreshAndObsoleteCallbacksCannotRestartPlayback() {
        pool.syncWindow(feed, 0)
        val original = audio.lastAudioFocusRequest
        pool.pauseForBackground()
        pool.syncWindow(feed, 0, resetUserPaused = false)
        original.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse(pool.isActivePlaying.value)
        assertSame(original, audio.lastAudioFocusRequest)
        pool.resumeFromForeground()
        assertTrue(pool.isActivePlaying.value)
        original.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertTrue(pool.isActivePlaying.value)
        audio.lastAudioFocusRequest.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        assertFalse(pool.isActivePlaying.value)
        pool.resumeFromForeground()
        assertFalse(pool.isActivePlaying.value)
    }
}
