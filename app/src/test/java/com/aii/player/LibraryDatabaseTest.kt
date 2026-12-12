package com.aii.player

import androidx.test.core.app.ApplicationProvider
import com.aii.player.data.db.LibraryDatabaseHelper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class LibraryDatabaseTest {

    private lateinit var db: LibraryDatabaseHelper

    @Before
    fun setUp() {
        db = LibraryDatabaseHelper(ApplicationProvider.getApplicationContext())
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun videoSongLabel_togglePersistsCorrectly() {
        val videoUri = "content://media/external/video/media/101"
        assertFalse(videoUri in db.getLabeledVideoUris())

        db.setVideoLabeled(videoUri, true)
        assertTrue(videoUri in db.getLabeledVideoUris())

        db.setVideoLabeled(videoUri, false)
        assertFalse(videoUri in db.getLabeledVideoUris())
    }

    @Test
    fun audioVideoPair_maintainsOneToOneIntegrityAndOffsetUpdates() {
        val audio1 = "content://media/external/audio/media/1"
        val audio2 = "content://media/external/audio/media/2"
        val video1 = "content://media/external/video/media/10"

        db.upsertPair(audio1, video1, videoOffsetMs = 2_500L)
        val initialPairs = db.getAllPairs()
        assertEquals(1, initialPairs.size)
        assertEquals(audio1, initialPairs[0].audioUri)
        assertEquals(video1, initialPairs[0].videoUri)
        assertEquals(2_500L, initialPairs[0].videoOffsetMs)
        assertTrue(video1 in db.getLabeledVideoUris())

        // Update offset
        db.updatePairOffset(audio1, -1_200L)
        assertEquals(-1_200L, db.getAllPairs().single().videoOffsetMs)

        // Linking same video to another audio replaces old 1:1 link cleanly
        db.upsertPair(audio2, video1, videoOffsetMs = 500L)
        val replaced = db.getAllPairs()
        assertEquals(1, replaced.size)
        assertEquals(audio2, replaced[0].audioUri)
        assertEquals(500L, replaced[0].videoOffsetMs)

        // Unlink
        db.deletePairByAudioUri(audio2)
        assertTrue(db.getAllPairs().isEmpty())
    }

    @Test
    fun searchHistory_capsAtTenNewestDeduplicatesAndDeletesIndividually() {
        for (i in 1..12) {
            db.addSearchHistory("query-$i", searchedAtMs = i * 1000L)
        }
        val capped = db.getSearchHistory()
        assertEquals(10, capped.size)
        assertEquals("query-12", capped.first())
        assertEquals("query-3", capped.last())
        assertFalse("query-1" in capped)
        assertFalse("query-2" in capped)

        // Re-inserting an older entry promotes it to index 0 without duplicating
        db.addSearchHistory("query-5", searchedAtMs = 99_000L)
        val promoted = db.getSearchHistory()
        assertEquals(10, promoted.size)
        assertEquals("query-5", promoted.first())
        assertEquals(1, promoted.count { it == "query-5" })

        // Individual deletion via X button
        db.removeSearchHistory("query-5")
        val afterDelete = db.getSearchHistory()
        assertEquals(9, afterDelete.size)
        assertFalse("query-5" in afterDelete)
        assertEquals("query-12", afterDelete.first())
    }

    @Test
    fun favorites_togglePersistsCorrectly() {
        val songKey = "content://media/external/audio/media/55"
        val videoKey = "content://media/external/video/media/88"
        assertTrue(db.getFavoriteKeys().isEmpty())

        db.setFavorite(songKey, true)
        db.setFavorite(videoKey, true)
        assertEquals(setOf(songKey, videoKey), db.getFavoriteKeys())

        db.setFavorite(songKey, false)
        assertEquals(setOf(videoKey), db.getFavoriteKeys())
    }

    @Test
    fun playHistory_recordsAndUpdatesTimestamps() {
        val songKey = "content://media/external/audio/media/77"
        val videoKey = "content://media/external/video/media/99"

        db.recordPlayed(listOf(songKey, videoKey), playedAtMs = 10_000L)
        val first = db.getPlayHistory()
        assertEquals(10_000L, first[songKey])
        assertEquals(10_000L, first[videoKey])

        db.recordPlayed(listOf(songKey), playedAtMs = 25_000L)
        val updated = db.getPlayHistory()
        assertEquals(25_000L, updated[songKey])
        assertEquals(10_000L, updated[videoKey])
    }

    @Test
    fun hiddenItems_bulkHideAndUnhidePersistsCorrectly() {
        val songUri = "content://media/external/audio/media/301"
        val video1Uri = "content://media/external/video/media/401"
        val video2Uri = "content://media/external/video/media/402"
        assertTrue(db.getHiddenUris().isEmpty())

        db.hideItems(listOf(songUri, video1Uri, video2Uri))
        assertEquals(setOf(songUri, video1Uri, video2Uri), db.getHiddenUris())

        db.unhideItems(listOf(songUri, video2Uri))
        assertEquals(setOf(video1Uri), db.getHiddenUris())
    }
}
