package com.aii.player.playback

/**
 * Pure position-conversion logic for instantaneous Audio <-> Video switching
 * with per-pair intro offset compensation.
 *
 * Sign convention:
 *   videoPositionMs = audioPositionMs + videoOffsetMs
 *
 * Example:
 *   If a Music Video has a 5,000 ms cinematic intro before the song starts,
 *   set videoOffsetMs = +5000L.
 *   - Switching from Audio at 10,000 ms -> Video seeks to 15,000 ms.
 *   - Switching from Video at 15,000 ms -> Audio seeks to 10,000 ms.
 */
object SyncPositionCalculator {

    fun audioToVideoPositionMs(
        audioPositionMs: Long,
        videoOffsetMs: Long,
        videoDurationMs: Long
    ): Long {
        val raw = audioPositionMs.coerceAtLeast(0L) + videoOffsetMs
        return clampToDuration(raw, videoDurationMs)
    }

    fun videoToAudioPositionMs(
        videoPositionMs: Long,
        videoOffsetMs: Long,
        audioDurationMs: Long
    ): Long {
        val raw = videoPositionMs.coerceAtLeast(0L) - videoOffsetMs
        return clampToDuration(raw, audioDurationMs)
    }

    private fun clampToDuration(positionMs: Long, durationMs: Long): Long {
        val nonNegative = positionMs.coerceAtLeast(0L)
        return if (durationMs > 0L) {
            nonNegative.coerceAtMost(durationMs)
        } else {
            nonNegative
        }
    }
}
