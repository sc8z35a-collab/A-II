package com.aii.player.playback

import kotlin.math.abs

/**
 * Pure position-conversion and closed-loop drift calibration logic for
 * zero-rewind, zero-gap Audio <-> Video switching.
 */
object SyncPositionCalculator {

    const val MAX_ACCEPTABLE_HANDOFF_DRIFT_MS = 12L
    const val MIN_HANDOFF_LEAD_MS = 0L
    const val MAX_HANDOFF_LEAD_MS = 1_200L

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

    /**
     * Updates the warm-seek lead compensation from live hardware clock drift:
     *   driftMs = activePlayerPosMs - standbyPlayerPosMs
     *
     * - driftMs > 0: standby landed BEHIND active (would sound like a backward rewind) -> add +driftMs to lead.
     * - driftMs < 0: standby landed AHEAD of active -> reduce lead by driftMs.
     */
    fun nextCalibrationLeadMs(previousLeadMs: Long, driftMs: Long): Long {
        return (previousLeadMs + driftMs).coerceIn(MIN_HANDOFF_LEAD_MS, MAX_HANDOFF_LEAD_MS)
    }

    fun isDriftWithinTolerance(
        driftMs: Long,
        toleranceMs: Long = MAX_ACCEPTABLE_HANDOFF_DRIFT_MS
    ): Boolean = abs(driftMs) <= toleranceMs

    private fun clampToDuration(positionMs: Long, durationMs: Long): Long {
        val nonNegative = positionMs.coerceAtLeast(0L)
        return if (durationMs > 0L) {
            nonNegative.coerceAtMost(durationMs)
        } else {
            nonNegative
        }
    }
}
