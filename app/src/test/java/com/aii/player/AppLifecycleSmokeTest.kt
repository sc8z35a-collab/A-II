package com.aii.player

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Looper
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.TrackKind
import com.aii.player.data.model.VideoItem
import com.aii.player.data.scanner.MediaStoreScanner
import com.aii.player.playback.PlaybackService
import com.aii.player.ui.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = AiiApplication::class)
class AppLifecycleSmokeTest {

    @Test
    fun playbackService_connectsWithCoordinatorAndStartsQueue() {
        val app = ApplicationProvider.getApplicationContext<AiiApplication>()
        val serviceController = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val service = serviceController.get()
            val binder = service.onBind(Intent(MediaSessionService.SERVICE_INTERFACE))
            assertNotNull("MediaSessionService binder must be non-null", binder)

            val componentName = ComponentName(app, PlaybackService::class.java)
            Shadows.shadowOf(app).setComponentNameAndServiceForBindService(componentName, binder)

            val vm = MainViewModel(app)
            val deadline = System.currentTimeMillis() + 5_000L
            while (vm.player.value == null && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(25)
            }
            val player = vm.player.value
            assertNotNull("MediaController must connect to PlaybackService", player)
            assertTrue(
                "MediaController must be granted COMMAND_PLAY_PAUSE",
                player!!.isCommandAvailable(androidx.media3.common.Player.COMMAND_PLAY_PAUSE)
            )
            assertTrue(
                "MediaController must be granted COMMAND_SET_MEDIA_ITEM",
                player.isCommandAvailable(androidx.media3.common.Player.COMMAND_SET_MEDIA_ITEM)
            )

            val dummyAudio = AudioItem(
                id = 1L,
                uriString = "content://media/external/audio/media/1",
                title = "Test Song",
                artist = "Artist",
                album = "Album",
                durationMs = 180_000L,
                mimeType = "audio/flac",
                dateAddedSec = 1_700_000_000L
            )
            val track = LibraryTrack(
                trackId = "audio:${dummyAudio.uriString}",
                title = dummyAudio.title,
                subtitle = dummyAudio.artist,
                kind = TrackKind.AUDIO_ONLY,
                audioItem = dummyAudio,
                videoItem = null,
                videoOffsetMs = 0L,
                durationMs = dummyAudio.durationMs,
                dateAddedSec = dummyAudio.dateAddedSec
            )

            vm.playFromList(listOf(track), 0, PlaybackMode.AUDIO)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(track.trackId, vm.currentTrack.value?.trackId)
            assertEquals(1, player.mediaItemCount)

            // Shuffle toggle propagates to coordinator state and Media3 player
            assertFalse(vm.shuffleEnabled.value)
            vm.coordinator.toggleShuffle()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertTrue(vm.shuffleEnabled.value)
            assertTrue(player.shuffleModeEnabled)

            // Hiding an actively playing media URI immediately purges it from active playback & queue
            vm.coordinator.syncMediaLibrary(
                updatedTracks = emptyList(),
                existingAudioUris = setOf(dummyAudio.uriString),
                existingVideoUris = emptySet(),
                hiddenUris = setOf(dummyAudio.uriString)
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertNull("Hidden playing track must be stopped and cleared", vm.currentTrack.value)
            assertEquals(0, player.mediaItemCount)

            // Settings opens cleanly without auto-running self-tests, and manual run produces real report
            vm.setSettingsOpen(true)
            assertTrue(vm.isSettingsOpen.value)
            assertNull("Opening Settings must not auto-run verification", vm.verificationReport.value)
            assertTrue(vm.autoHidePlayerUi.value)
            vm.setAutoHidePlayerUi(false)
            assertEquals(false, vm.autoHidePlayerUi.value)

            vm.runManualPipelineVerification()
            val verifyDeadline = System.currentTimeMillis() + 10_000L
            while (vm.verificationReport.value == null && System.currentTimeMillis() < verifyDeadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(25)
            }
            val report = vm.verificationReport.value
            assertNotNull("Manual verification must populate report", report)
            assertTrue("Manual real DefaultAudioSink verification must pass", report!!.allLosslessChecksPassed)
            assertEquals(0, report.audioProcessorCount)
            vm.setSettingsOpen(false)

            // Top-bar Favorites toggle and Shorts single-Back exit return to previous tab cleanly
            vm.toggleFavoritesTab()
            assertEquals(com.aii.player.ui.MainTab.FAVORITES, vm.selectedTab.value)
            vm.exitFavoritesToPreviousTab()
            assertEquals(com.aii.player.ui.MainTab.MEDIA, vm.selectedTab.value)

            vm.selectTab(com.aii.player.ui.MainTab.SHORTS)
            assertEquals(com.aii.player.ui.MainTab.SHORTS, vm.selectedTab.value)
            vm.exitShortsToNormal()
            assertEquals(com.aii.player.ui.MainTab.MEDIA, vm.selectedTab.value)
        } finally {
            app.playbackCoordinator.release()
            serviceController.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun mainActivity_composesCleanlyWithHdrModeAndBoundService() {
        val app = ApplicationProvider.getApplicationContext<AiiApplication>()
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.READ_MEDIA_AUDIO,
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.POST_NOTIFICATIONS
        )
        val serviceController = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val binder = serviceController.get().onBind(Intent(MediaSessionService.SERVICE_INTERFACE))
            Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
                ComponentName(app, PlaybackService::class.java),
                binder!!
            )

            val activityController = Robolectric.buildActivity(MainActivity::class.java).setup()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val activity = activityController.get()
            assertNotNull(activity)
            assertEquals(
                "MainActivity must request HDR colorMode on window",
                ActivityInfo.COLOR_MODE_HDR,
                activity.window.colorMode
            )
            activityController.pause().stop().destroy()
        } finally {
            app.playbackCoordinator.release()
            serviceController.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun partialVisualPermission_isRecognizedByMediaStoreScanner() {
        val app = ApplicationProvider.getApplicationContext<AiiApplication>()
        val scanner = MediaStoreScanner(app)
        assertFalse(scanner.hasVideoPermission())

        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        assertTrue(
            "Android 14+ READ_MEDIA_VISUAL_USER_SELECTED must grant video scanning",
            scanner.hasVideoPermission()
        )
    }

    @Test
    fun playFromList_beforeControllerConnects_replaysImmediatelyOnConnect() {
        val app = ApplicationProvider.getApplicationContext<AiiApplication>()
        val serviceController = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val binder = serviceController.get().onBind(Intent(MediaSessionService.SERVICE_INTERFACE))
            Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
                ComponentName(app, PlaybackService::class.java),
                binder!!
            )

            val dummyAudio = AudioItem(
                id = 2L,
                uriString = "content://media/external/audio/media/2",
                title = "Instant Tap Song",
                artist = "Artist",
                album = "Download",
                durationMs = 200_000L,
                mimeType = "audio/mpeg",
                dateAddedSec = 1_700_000_001L
            )
            val track = LibraryTrack(
                trackId = "audio:${dummyAudio.uriString}",
                title = dummyAudio.title,
                subtitle = dummyAudio.artist,
                kind = TrackKind.AUDIO_ONLY,
                audioItem = dummyAudio,
                videoItem = null,
                videoOffsetMs = 0L,
                durationMs = dummyAudio.durationMs,
                dateAddedSec = dummyAudio.dateAddedSec
            )

            val vm = MainViewModel(app)
            // Call playFromList immediately BEFORE idling Looper / awaiting MediaController bind
            vm.playFromList(listOf(track), 0, PlaybackMode.AUDIO)
            assertEquals("currentTrack must update immediately on tap", track.trackId, vm.currentTrack.value?.trackId)

            val deadline = System.currentTimeMillis() + 5_000L
            while ((vm.player.value == null || vm.player.value?.mediaItemCount == 0) && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(25)
            }
            assertNotNull("Player must connect", vm.player.value)
            assertEquals("Queued track must replay onto player upon connect", 1, vm.player.value?.mediaItemCount)
            assertEquals(track.trackId, vm.player.value?.currentMediaItem?.mediaId)
        } finally {
            app.playbackCoordinator.release()
            serviceController.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun navigationAndPlaybackHistory_previousReturnsLastPlayedAndNextAdvancesQueue() {
        val app = ApplicationProvider.getApplicationContext<AiiApplication>()
        val serviceController = Robolectric.buildService(PlaybackService::class.java).create()
        try {
            val binder = serviceController.get().onBind(Intent(MediaSessionService.SERVICE_INTERFACE))
            Shadows.shadowOf(app).setComponentNameAndServiceForBindService(
                ComponentName(app, PlaybackService::class.java),
                binder!!
            )

            val vm = MainViewModel(app)
            val deadline = System.currentTimeMillis() + 5_000L
            while (vm.player.value == null && System.currentTimeMillis() < deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(25)
            }

            // Default dense grid ("一覧") is ON and unified 3-tab bottom bar toggles Songs <-> Videos
            assertTrue("36-item grid view must be default", vm.isDenseGridMode.value)
            assertEquals(com.aii.player.ui.MainTab.MEDIA, vm.selectedTab.value)
            assertEquals(com.aii.player.ui.MediaLibraryMode.SONGS, vm.mediaLibraryMode.value)
            vm.selectTab(com.aii.player.ui.MainTab.MEDIA)
            assertEquals(com.aii.player.ui.MediaLibraryMode.VIDEOS, vm.mediaLibraryMode.value)
            vm.selectTab(com.aii.player.ui.MainTab.MEDIA)
            assertEquals(com.aii.player.ui.MediaLibraryMode.SONGS, vm.mediaLibraryMode.value)

            // Two 32x32 black H.264 frames, 60s each. Corrupt files trigger automatic
            // error recovery, racing the manual Previous and Next commands in this test.
            val fixture = requireNotNull(javaClass.getResourceAsStream("/navigation.mp4")).use { it.readBytes() }
            val tempFiles = (1..5).map { idx ->
                java.io.File(app.cacheDir, "nav_test_video_$idx.mp4").apply {
                    writeBytes(fixture)
                }
            }
            try {
                val queue = tempFiles.mapIndexed { i, file ->
                    val idx = i + 1
                    val v = VideoItem(
                        id = idx.toLong(),
                        uriString = android.net.Uri.fromFile(file).toString(),
                        title = "Video $idx",
                        displayName = "video_$idx.mp4",
                        durationMs = 120_000L,
                        mimeType = "video/mp4",
                        dateAddedSec = 1_700_000_000L + idx,
                        width = 32,
                        height = 32,
                        artist = "Creator $idx"
                    )
                    LibraryTrack(
                        trackId = "video:${v.uriString}",
                        title = v.title,
                        subtitle = v.artist,
                        kind = TrackKind.VIDEO_LABELED,
                        audioItem = null,
                        videoItem = v,
                        videoOffsetMs = 0L,
                        durationMs = v.durationMs,
                        dateAddedSec = v.dateAddedSec
                    )
                }

                assertNotNull("Controller must connect for navigation checks", vm.player.value)
                // Play Video 2, then jump to Video 5 -> Previous must return to Video 2 (previously played!)
                vm.playFromList(queue, 1, PlaybackMode.VIDEO)
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertEquals(queue[1].trackId, vm.currentTrack.value?.trackId)

                vm.playFromList(queue, 4, PlaybackMode.VIDEO)
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertEquals(queue[4].trackId, vm.currentTrack.value?.trackId)
                assertEquals(
                    "Previous carousel preview must point to previously played Video 2",
                    queue[1].trackId,
                    vm.previousTrack.value?.trackId
                )

                vm.coordinator.skipPrevious()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertEquals(
                    "skipPrevious must return to previously played Video 2",
                    queue[1].trackId,
                    vm.currentTrack.value?.trackId
                )

                // From Video 2, skipNext must advance to next video in queue (Video 3)
                vm.coordinator.skipNext()
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                assertEquals(
                    "skipNext must advance to Video 3",
                    queue[2].trackId,
                    vm.currentTrack.value?.trackId
                )
            } finally {
                tempFiles.forEach { it.delete() }
            }
        } finally {
            app.playbackCoordinator.release()
            serviceController.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
