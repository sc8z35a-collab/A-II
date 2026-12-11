package com.aii.player

import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.SmartLinkMatcher
import com.aii.player.data.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartLinkMatcherTest {

    @Test
    fun rankVideosForAudio_putsMatchingMvAtTopWithDurationDelta() {
        val song = AudioItem(
            id = 1,
            uriString = "content://audio/1",
            title = "Night Dancer",
            artist = "imase",
            album = "Single",
            durationMs = 210_000L,
            mimeType = "audio/flac",
            sizeBytes = 25_000_000L,
            dateAddedSec = 100L,
            albumId = 1L,
            relativePath = "Music/"
        )

        val unrelated = VideoItem(
            id = 10,
            uriString = "content://video/10",
            title = "Holiday Vlog",
            displayName = "Holiday Vlog.mp4",
            durationMs = 600_000L,
            mimeType = "video/mp4",
            sizeBytes = 100_000_000L,
            dateAddedSec = 200L,
            width = 1920,
            height = 1080,
            relativePath = "DCIM/"
        )

        val matchingMv = VideoItem(
            id = 20,
            uriString = "content://video/20",
            title = "Night Dancer (Official Music Video)",
            displayName = "Night Dancer [MV].mp4",
            durationMs = 214_000L,
            mimeType = "video/mp4",
            sizeBytes = 80_000_000L,
            dateAddedSec = 150L,
            width = 1920,
            height = 1080,
            relativePath = "Movies/"
        )

        val ranked = SmartLinkMatcher.rankVideosForAudio(song, listOf(unrelated, matchingMv))
        assertEquals(2, ranked.size)
        assertEquals(matchingMv.uriString, ranked[0].item.uriString)
        assertTrue(ranked[0].isRecommended)
        assertEquals(4_000L, ranked[0].durationDeltaMs)
    }
}
