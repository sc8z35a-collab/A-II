package com.aii.player.data.model

import androidx.compose.runtime.Immutable

enum class PlaybackMode {
    AUDIO,
    VIDEO
}

enum class TrackKind {
    AUDIO_ONLY,
    VIDEO_LABELED,
    PAIRED
}

@Immutable
data class AudioItem(
    val id: Long,
    val uriString: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val mimeType: String,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val albumId: Long,
    val relativePath: String
) {
    val durationText: String = formatCompactDuration(durationMs)
}

@Immutable
data class VideoItem(
    val id: Long,
    val uriString: String,
    val title: String,
    val displayName: String,
    val durationMs: Long,
    val mimeType: String,
    val sizeBytes: Long,
    val dateAddedSec: Long,
    val width: Int,
    val height: Int,
    val relativePath: String,
    val artist: String = ""
) {
    val durationText: String = formatCompactDuration(durationMs)
}

@Immutable
data class MediaPair(
    val audioUri: String,
    val videoUri: String,
    val videoOffsetMs: Long = 0L,
    val customTitle: String? = null,
    val updatedAtMs: Long = 0L
)

@Immutable
data class LibraryTrack(
    val trackId: String,
    val title: String,
    val subtitle: String,
    val kind: TrackKind,
    val audioItem: AudioItem? = null,
    val videoItem: VideoItem? = null,
    val videoOffsetMs: Long = 0L,
    val durationMs: Long,
    val dateAddedSec: Long
) {
    val hasVideo: Boolean get() = videoItem != null
    val hasAudioSource: Boolean get() = audioItem != null
    val isPaired: Boolean get() = audioItem != null && videoItem != null
    val durationText: String = formatCompactDuration(durationMs)
    val metaLine: String = if (subtitle.isNotBlank()) "$subtitle • $durationText" else durationText
    val thumbnailUri: String? get() = audioItem?.uriString ?: videoItem?.uriString
    val thumbnailAlbumId: Long? get() = audioItem?.albumId
    val isVideoThumbnail: Boolean get() = audioItem == null
    val favoriteKey: String get() = audioItem?.uriString ?: videoItem?.uriString ?: trackId

    fun uriForMode(mode: PlaybackMode): String = when (mode) {
        PlaybackMode.AUDIO -> audioItem?.uriString ?: requireNotNull(videoItem).uriString
        PlaybackMode.VIDEO -> videoItem?.uriString ?: requireNotNull(audioItem).uriString
    }

    fun durationForMode(mode: PlaybackMode): Long = when (mode) {
        PlaybackMode.AUDIO -> audioItem?.durationMs ?: videoItem?.durationMs ?: durationMs
        PlaybackMode.VIDEO -> videoItem?.durationMs ?: audioItem?.durationMs ?: durationMs
    }

    fun mimeTypeForMode(mode: PlaybackMode): String = when (mode) {
        PlaybackMode.AUDIO -> audioItem?.mimeType ?: videoItem?.mimeType ?: ""
        PlaybackMode.VIDEO -> videoItem?.mimeType ?: audioItem?.mimeType ?: ""
    }
}

fun formatCompactDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val seconds = totalSec % 60L
    return if (hours > 0L) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}

/**
 * Merges device audio files, user-labeled "song" videos, and Audio<->Video pairs
 * into a unified library list without duplicating paired items.
 */
object LibraryMergeEngine {

    fun merge(
        audios: List<AudioItem>,
        videos: List<VideoItem>,
        labeledVideoUris: Set<String>,
        pairs: List<MediaPair>
    ): List<LibraryTrack> {
        val audioByUri = audios.associateBy { it.uriString }
        val videoByUri = videos.associateBy { it.uriString }

        val pairedAudioUris = HashSet<String>()
        val pairedVideoUris = HashSet<String>()
        val result = ArrayList<LibraryTrack>(audios.size + labeledVideoUris.size)

        for (pair in pairs) {
            val audio = audioByUri[pair.audioUri] ?: continue
            val video = videoByUri[pair.videoUri] ?: continue
            if (!pairedAudioUris.add(audio.uriString)) continue
            if (!pairedVideoUris.add(video.uriString)) {
                pairedAudioUris.remove(audio.uriString)
                continue
            }

            result += LibraryTrack(
                trackId = "pair:${audio.uriString}",
                title = pair.customTitle?.takeIf { it.isNotBlank() } ?: audio.title,
                subtitle = audio.artist.ifBlank { video.artist },
                kind = TrackKind.PAIRED,
                audioItem = audio,
                videoItem = video,
                videoOffsetMs = pair.videoOffsetMs,
                durationMs = audio.durationMs.takeIf { it > 0 } ?: video.durationMs,
                dateAddedSec = maxOf(audio.dateAddedSec, video.dateAddedSec)
            )
        }

        for (audio in audios) {
            if (audio.uriString in pairedAudioUris) continue
            result += LibraryTrack(
                trackId = "audio:${audio.uriString}",
                title = audio.title,
                subtitle = audio.artist.ifBlank { audio.album },
                kind = TrackKind.AUDIO_ONLY,
                audioItem = audio,
                videoItem = null,
                videoOffsetMs = 0L,
                durationMs = audio.durationMs,
                dateAddedSec = audio.dateAddedSec
            )
        }

        for (video in videos) {
            if (video.uriString in pairedVideoUris) continue
            if (video.uriString !in labeledVideoUris) continue
            result += LibraryTrack(
                trackId = "video:${video.uriString}",
                title = video.title,
                subtitle = video.artist,
                kind = TrackKind.VIDEO_LABELED,
                audioItem = null,
                videoItem = video,
                videoOffsetMs = 0L,
                durationMs = video.durationMs,
                dateAddedSec = video.dateAddedSec
            )
        }

        return result.sortedWith(
            compareByDescending<LibraryTrack> { it.dateAddedSec }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }
        )
    }
}
