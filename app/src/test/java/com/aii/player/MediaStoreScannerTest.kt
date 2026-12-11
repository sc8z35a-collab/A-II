package com.aii.player

import com.aii.player.data.scanner.MediaStoreScanner
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStoreScannerTest {

    @Test
    fun excludesAndroidIsRecordingFlag() {
        assertTrue(
            MediaStoreScanner.isRecordingAudio(
                isRecordingFlag = 1,
                relativePath = "Music/",
                displayName = "memo.m4a",
                title = "Memo",
                mimeType = "audio/mp4"
            )
        )
    }

    @Test
    fun excludesHyperOsAndAndroidRecordingFolders() {
        assertTrue(
            MediaStoreScanner.isRecordingAudio(
                isRecordingFlag = 0,
                relativePath = "MIUI/sound_recorder/",
                displayName = "20261211_120000.mp3",
                title = "20261211_120000",
                mimeType = "audio/mpeg"
            )
        )
        assertTrue(
            MediaStoreScanner.isRecordingAudio(
                isRecordingFlag = 0,
                relativePath = "MIUI/sound_recorder/call_rec/",
                displayName = "Call@09012345678.mp3",
                title = "Call@09012345678",
                mimeType = "audio/mpeg"
            )
        )
        assertTrue(
            MediaStoreScanner.isRecordingAudio(
                isRecordingFlag = 0,
                relativePath = "Recordings/Standard Recordings/",
                displayName = "Voice 001.m4a",
                title = "Voice 001",
                mimeType = "audio/mp4"
            )
        )
    }

    @Test
    fun excludesVoiceOnlyMimeTypesAndCallRecordingNames() {
        assertTrue(
            MediaStoreScanner.isRecordingAudio(
                isRecordingFlag = 0,
                relativePath = "Download/",
                displayName = "memo.amr",
                title = "memo",
                mimeType = "audio/amr"
            )
        )
        assertTrue(
            MediaStoreScanner.isRecordingAudio(
                isRecordingFlag = 0,
                relativePath = "Download/",
                displayName = "通話録音_2026.m4a",
                title = "通話録音_2026",
                mimeType = "audio/mp4"
            )
        )
    }

    @Test
    fun keepsNormalMusicAndDownloadedSongsIncludingTitlesContainingRecord() {
        assertFalse(
            MediaStoreScanner.isRecordingAudio(
                isRecordingFlag = 0,
                relativePath = "Music/Albums/",
                displayName = "Broken Record.flac",
                title = "Broken Record",
                mimeType = "audio/flac"
            )
        )
        assertFalse(
            MediaStoreScanner.isRecordingAudio(
                isRecordingFlag = 0,
                relativePath = "Download/",
                displayName = "Favorite Track.mp3",
                title = "Favorite Track",
                mimeType = "audio/mpeg"
            )
        )
        assertFalse(
            MediaStoreScanner.isRecordingAudio(
                isRecordingFlag = 0,
                relativePath = "Download/HiRes/",
                displayName = "Track01.wav",
                title = "Track01",
                mimeType = "audio/wav"
            )
        )
    }
}
