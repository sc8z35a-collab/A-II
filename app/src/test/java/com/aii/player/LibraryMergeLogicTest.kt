package com.aii.player

import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.LibraryMergeEngine
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.PlaybackMode
import com.aii.player.data.model.TrackKind
import com.aii.player.data.model.VideoItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryMergeLogicTest {

    private fun sampleAudio(id: Long, title: String) = AudioItem(
        id = id,
        uriString = "content://media/external/audio/media/$id",
        title = title,
        artist = "Artist $id",
        album = "Album $id",
        durationMs = 200_000L,
        mimeType = "audio/flac",
        sizeBytes = 30_000_000L,
        dateAddedSec = 1000L + id,
        albumId = id,
        relativePath = "Music/"
    )

    private fun sampleVideo(id: Long, title: String) = VideoItem(
        id = id,
        uriString = "content://media/external/video/media/$id",
        title = title,
        displayName = "$title.mp4",
        durationMs = 210_000L,
        mimeType = "video/mp4",
        sizeBytes = 80_000_000L,
        dateAddedSec = 1000L + id,
        width = 1920,
        height = 1080,
        relativePath = "Movies/"
    )

    @Test
    fun pairedAudioAndVideo_mergeIntoSingleTrackWithoutDuplication() {
        val a1 = sampleAudio(1, "Song One")
        val a2 = sampleAudio(2, "Song Two")
        val v1 = sampleVideo(10, "Song One MV")
        val v2 = sampleVideo(20, "Live Performance")
        val v3 = sampleVideo(30, "Random Camera Clip")

        val merged = LibraryMergeEngine.merge(
            audios = listOf(a1, a2),
            videos = listOf(v1, v2, v3),
            labeledVideoUris = setOf(v1.uriString, v2.uriString), // v3 is NOT checked
            pairs = listOf(
                MediaPair(
                    audioUri = a1.uriString,
                    videoUri = v1.uriString,
                    videoOffsetMs = 3_500L
                )
            )
        )

        // Expected: 3 tracks total -> (a1+v1 merged), (a2 standalone), (v2 standalone labeled)
        // v3 must NOT appear because user did not check it.
        assertEquals(3, merged.size)

        val paired = merged.first { it.kind == TrackKind.PAIRED }
        assertEquals(a1.uriString, paired.uriForMode(PlaybackMode.AUDIO))
        assertEquals(v1.uriString, paired.uriForMode(PlaybackMode.VIDEO))
        assertEquals(3_500L, paired.videoOffsetMs)
        assertTrue(paired.isPaired)

        val standaloneAudio = merged.first { it.kind == TrackKind.AUDIO_ONLY }
        assertEquals(a2.uriString, standaloneAudio.uriForMode(PlaybackMode.AUDIO))

        val labeledVideo = merged.first { it.kind == TrackKind.VIDEO_LABELED }
        assertEquals(v2.uriString, labeledVideo.uriForMode(PlaybackMode.AUDIO))
        assertEquals(v2.uriString, labeledVideo.uriForMode(PlaybackMode.VIDEO))
    }
}
