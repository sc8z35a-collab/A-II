package com.aii.player

import android.os.Looper
import android.os.SystemClock
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.common.Player
import androidx.media3.session.SessionResult
import com.aii.player.playback.PlaybackService
import com.google.common.util.concurrent.SettableFuture
import java.util.concurrent.TimeUnit
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = AiiApplication::class)
class PlaybackHandoffTest {
    @Test fun unreadableRepeatAllQueueStopsAfterOnePass() {
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        val file = java.io.File(service.cacheDir, "broken.mp4")
        try {
            file.writeBytes(byteArrayOf(0, 0, 0, 0))
            val player = PlaybackService::class.java.getDeclaredField("activePlayer")
                .also { it.isAccessible = true }.get(service) as ExoPlayer
            var errors = 0
            player.addListener(object : Player.Listener {
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) { errors++ }
            })
            val items = (1..3).map {
                androidx.media3.common.MediaItem.Builder()
                    .setMediaId(it.toString()).setUri(android.net.Uri.fromFile(file)).build()
            }
            player.repeatMode = Player.REPEAT_MODE_ALL
            player.setMediaItems(items)
            player.playWhenReady = true
            player.prepare()
            val main = Shadows.shadowOf(Looper.getMainLooper())
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
            while (player.playWhenReady && errors <= items.size && System.nanoTime() < deadline) {
                main.idleFor(100L, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }
            assertFalse("Unreadable queue did not stop after $errors errors (state=${player.playbackState}, index=${player.currentMediaItemIndex})", player.playWhenReady)
            assertEquals(items.size, errors)
            assertEquals(Player.STATE_IDLE, player.playbackState)
        } finally {
            controller.destroy()
            file.delete()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test fun bufferingMustResolveByDeadline() {
        val controller = Robolectric.buildService(PlaybackService::class.java).create()
        val service = controller.get()
        try {
            val cls = PlaybackService::class.java
            fun field(key: String) = cls.getDeclaredField(key).also { it.isAccessible = true }
            val session = field("mediaSession").get(service)
            val oldPlayer = field("activePlayer").get(service) as ExoPlayer
            val future = SettableFuture.create<SessionResult>()
            var polls = 0
            val nextPlayer = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, _ ->
                when (method.name) {
                    "getVolume" -> 0f
                    "getPlayWhenReady" -> true
                    "getPlaybackState" -> { polls++; Player.STATE_BUFFERING }
                    "isPlaying" -> false
                    "stop", "release", "removeListener" -> null
                    else -> throw AssertionError("Unexpected call " + method.name)
                }
            } as ExoPlayer
            field("standbyPlayer").set(service, nextPlayer)
            field("pendingSwitchFuture").set(service, future)
            val timeout = field("MAX_TOTAL_HANDOFF_MS").getLong(null)
            val start = SystemClock.elapsedRealtime()
            val method = cls.declaredMethods.single { it.name == "startPhaseLockedCalibration" }
            method.isAccessible = true
            method.invoke(service, oldPlayer, nextPlayer, object : Player.Listener {}, session, 0, 0L, 120_000L, true)
            val main = Shadows.shadowOf(Looper.getMainLooper())
            main.idleFor(timeout * 2, TimeUnit.MILLISECONDS)
            val prevPolls = polls
            main.idleFor(1000L, TimeUnit.MILLISECONDS)
            assertEquals("Polling must stop at the deadline", prevPolls, polls)
            assertTrue("Standby player was polled", polls > 0)
            assertTrue("Test must advance past the configured deadline", SystemClock.elapsedRealtime() - start > timeout)
            assertTrue("Switch request remained pending during a persistent buffering state",future.isDone)
            assertTrue(future.get().resultCode < 0)
        } finally {
            controller.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
