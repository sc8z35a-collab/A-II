package com.aii.player

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.os.Looper
import androidx.media3.session.MediaSessionService
import androidx.test.core.app.ApplicationProvider
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.TrackKind
import com.aii.player.playback.PlaybackService
import com.aii.player.ui.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
                sizeBytes = 10_000_000L,
                dateAddedSec = 1_700_000_000L,
                albumId = 10L,
                relativePath = "Music/"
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

            // Settings opens cleanly without triggering UI self-tests and persists auto-hide UI setting
            vm.setSettingsOpen(true)
            assertTrue(vm.isSettingsOpen.value)
            assertTrue(vm.autoHidePlayerUi.value)
            vm.setAutoHidePlayerUi(false)
            assertEquals(false, vm.autoHidePlayerUi.value)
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
    fun mainActivity_composesCleanlyWithPermissionsAndBoundService() {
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
            assertNotNull(activityController.get())
            activityController.pause().stop().destroy()
        } finally {
            app.playbackCoordinator.release()
            serviceController.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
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
                sizeBytes = 5_000_000L,
                dateAddedSec = 1_700_000_001L,
                albumId = 99L,
                relativePath = "Download/"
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

            val queue = (1..5).map { idx ->
                val v = com.aii.player.data.model.VideoItem(
                    id = idx.toLong(),
                    uriString = "content://media/external/video/media/$idx",
                    title = "Video $idx",
                    displayName = "video_$idx.mp4",
                    durationMs = 120_000L,
                    mimeType = "video/mp4",
                    sizeBytes = 5_000_000L,
                    dateAddedSec = 1_700_000_000L + idx,
                    width = 1920,
                    height = 1080,
                    relativePath = "Movies/",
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

            // Play Video 2, then jump to Video 5 -> Previous must return to Video 2 (previously played!)
            vm.playFromList(queue, 1, PlaybackMode.VIDEO)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals("video:content://media/external/video/media/2", vm.currentTrack.value?.trackId)

            vm.playFromList(queue, 4, PlaybackMode.VIDEO)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals("video:content://media/external/video/media/5", vm.currentTrack.value?.trackId)
            assertEquals(
                "Previous carousel preview must point to previously played Video 2",
                "video:content://media/external/video/media/2",
                vm.previousTrack.value?.trackId
            )

            vm.coordinator.skipPrevious()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                "skipPrevious must return to previously played Video 2",
                "video:content://media/external/video/media/2",
                vm.currentTrack.value?.trackId
            )

            // From Video 2, skipNext must advance to next video in queue (Video 3)
            vm.coordinator.skipNext()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                "skipNext must advance to Video 3",
                "video:content://media/external/video/media/3",
                vm.currentTrack.value?.trackId
            )
        } finally {
            app.playbackCoordinator.release()
            serviceController.destroy()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
