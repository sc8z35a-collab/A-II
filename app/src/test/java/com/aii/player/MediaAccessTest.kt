package com.aii.player

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.aii.player.data.db.LibraryDatabaseHelper
import com.aii.player.data.repository.LibraryRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

class TestMediaProvider : ContentProvider() {
    var ids = listOf(10L, 20L)
    var invalidColumns = false
    var unavailable: String? = null
    override fun onCreate() = true
    override fun getType(uri: Uri) = "video/mp4"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        if (invalidColumns) return MatrixCursor(arrayOf("_id"))
        val cols = projection ?: arrayOf("_id")
        val cursor = MatrixCursor(cols)
        for (id in ids) cursor.addRow(cols.map { col ->
            when (col) {
                "_id" -> id
                "title" -> "video$id"
                "_display_name" -> "video$id.mp4"
                "artist" -> "Artist"
                "is_recording" -> if (unavailable == "recording") 1 else 0
                "_size" -> if (id == 20L && unavailable == "empty") 0 else 1_000_000
                "duration" -> if (id == 20L && unavailable == "short") 500 else 30000
                "volume_name" -> MediaStore.VOLUME_EXTERNAL_PRIMARY
                "is_trashed", "is_pending" -> if (id == 20L && col == unavailable) 1 else 0
                "width" -> 1920
                "height" -> 1080
                "mime_type" -> "video/mp4"
                else -> 0
            }
        }.toTypedArray<Any>())
        if (unavailable == "loading") {
            cursor.extras = android.os.Bundle().apply { putBoolean(android.provider.DocumentsContract.EXTRA_LOADING, true) }
        }
        return cursor
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = AiiApplication::class)
class MediaAccessTest {
    private val video = "content://media/external/video/media/20"
    private val audio = "content://media/external/audio/media/100"

    private fun describe(db: LibraryDatabaseHelper, library: LibraryRepository): Map<String, Boolean> {
        return mapOf(
            "pair" to db.getAllPairs().any { it.videoUri == video },
            "favorite" to (video in db.getFavoriteKeys()),
            "hidden" to (video in db.getHiddenUris()),
            "label" to (video in db.getLabeledVideoUris()),
            "history" to (video in db.getPlayHistory().keys),
            "shortResume" to (video == library.getLastShortUri())
        )
    }

    private fun checkPersistence(scenario: String) = runBlocking {
        val app = ApplicationProvider.getApplicationContext<AiiApplication>()
        val permissions = Shadows.shadowOf(app)
        val provider = Robolectric.setupContentProvider(TestMediaProvider::class.java, MediaStore.AUTHORITY)
        permissions.grantPermissions(Manifest.permission.READ_MEDIA_VIDEO)
        val db = LibraryDatabaseHelper(app)
        try {
            db.upsertPair(audio, video, videoOffsetMs = 2000)
            db.setFavorite(video, true)
            db.hideItems(listOf(video))
            db.recordPlayed(listOf(video), playedAtMs = 42000L)
            val library = app.libraryRepository
            library.saveShortResumeState(video, 3450L, false)
            library.refreshAll()
            assertEquals(setOf("content://media/external/video/media/10",video), library.deviceMediaSnapshot.value.existingVideoUris)
            val before = describe(db, library)
            assertFalse("full-access baseline", false in before.values)
            when (scenario) {
                "partial" -> {
                    permissions.denyPermissions(Manifest.permission.READ_MEDIA_VIDEO)
                    permissions.grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
                    assertEquals(PackageManager.PERMISSION_DENIED, app.checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO))
                    assertEquals(PackageManager.PERMISSION_GRANTED, app.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
                    provider.ids = listOf(10L)
                }
                "denied" -> permissions.denyPermissions(Manifest.permission.READ_MEDIA_VIDEO)
                "incomplete" -> provider.invalidColumns = true
                "loading" -> {
                    provider.ids = listOf(10L)
                    provider.unavailable = scenario
                }
                else -> provider.unavailable = scenario
            }
            library.refreshAll()
            val after = describe(db, library)
            assertEquals(before, after)
            val expected = if (scenario in setOf("denied", "incomplete", "loading")) emptyList() else listOf(10L)
            assertEquals(expected, library.videoItems.value.map { it.id })
            assertTrue(library.hiddenVideoItems.value.isEmpty())
            assertTrue(library.deviceMediaSnapshot.value.recentlyPurgedUris.isEmpty())
            provider.ids = listOf(10L,20L)
            provider.invalidColumns = false
            provider.unavailable = null
            permissions.grantPermissions(Manifest.permission.READ_MEDIA_VIDEO)
            library.refreshAll()
            val restored = describe(db, library)
            assertEquals(listOf(20L), library.hiddenVideoItems.value.map { it.id })
            assertEquals(3450L, library.getLastShortPositionMs())
            assertEquals("Metadata should survive a change of scope or an incomplete scan", before, restored)
            provider.ids = listOf(10L)
            library.refreshAll()
            assertFalse("Confirmed deletion must still clear metadata", true in describe(db, library).values)
        } finally {
            db.close()
        }
    }

    @Test
    @Config(sdk = [29, 30, 34, 37])
    fun resumeStateSurvivesPermissionAndPendingChangesAcrossAndroidVersions() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<AiiApplication>()
        val permissions = Shadows.shadowOf(app)
        val provider = Robolectric.setupContentProvider(TestMediaProvider::class.java, MediaStore.AUTHORITY)
        val library = app.libraryRepository
        val grant = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        suspend fun checkVisible(vararg ids: Long) {
            assertTrue(library.refreshAll())
            assertEquals(ids.toList(), library.videoItems.value.map { it.id })
        }

        permissions.grantPermissions(grant)
        checkVisible(10, 20)
        library.saveShortResumeState(video, 4455L, false)
        provider.unavailable = "is_pending"
        checkVisible(10)
        assertEquals(video, library.getLastShortUri())
        permissions.denyPermissions(grant)
        checkVisible()
        assertEquals(video, library.getLastShortUri())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            permissions.grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
            provider.ids = listOf(10L)
            checkVisible(10)
            assertEquals(video, library.getLastShortUri())
        }
        provider.ids = listOf(10L, 20L)
        provider.unavailable = null
        permissions.grantPermissions(grant)
        checkVisible(10, 20)
        assertEquals(4455L, library.getLastShortPositionMs())
        provider.ids = listOf(10L)
        checkVisible(10)
        assertNull(library.getLastShortUri())
    }

    @Test fun loadingCursorIsNotACompletedScan() = checkPersistence("loading")
    @Test fun trashedVideoCanBeRestored() = checkPersistence("is_trashed")
    @Test fun pendingVideoCanBeRestored() = checkPersistence("is_pending")
    @Test fun temporarilyEmptyVideoCanBeRestored() = checkPersistence("empty")
    @Test fun filteredDurationIsNotADeletion() = checkPersistence("short")
    @Test fun partialGrantKeepsMetadata() = checkPersistence("partial")
    @Test fun noGrantKeepsMetadata() = checkPersistence("denied")
    @Test fun incompleteCursorKeepsMetadata() = checkPersistence("incomplete")
    @Test fun concurrentTogglesCancelEachOther() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<AiiApplication>()
        val library = app.libraryRepository
        kotlinx.coroutines.coroutineScope {
            repeat(2) { launch { library.toggleFavorite(video) } }
        }
        assertFalse(video in library.favoriteKeys.value)
    }

    @Test fun temporarilyExcludedRecordingKeepsItsFavorite() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<AiiApplication>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        val provider = Robolectric.setupContentProvider(TestMediaProvider::class.java, MediaStore.AUTHORITY)
        provider.ids = listOf(100L)
        val library = app.libraryRepository
        library.refreshAll()
        assertEquals(audio, library.audioItems.value.single().uriString)
        library.toggleFavorite(audio)
        provider.unavailable = "recording"
        library.refreshAll()
        assertTrue(library.audioItems.value.isEmpty())
        assertTrue(audio in library.favoriteKeys.value)
        provider.unavailable = null
        library.refreshAll()
        assertEquals(audio, library.audioItems.value.single().uriString)
        assertTrue(audio in library.favoriteKeys.value)
        provider.ids = emptyList()
        library.refreshAll()
        assertFalse(audio in library.favoriteKeys.value)
    }

    @Test fun verifyUsbPermission() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        // Robolectric does not automatically grant normal manifest permissions to the process.
        val info = ctx.packageManager.getPackageInfo(ctx.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_PERMISSIONS.toLong()))
        assertTrue(Manifest.permission.MODIFY_AUDIO_SETTINGS in info.requestedPermissions.orEmpty())
    }
}
