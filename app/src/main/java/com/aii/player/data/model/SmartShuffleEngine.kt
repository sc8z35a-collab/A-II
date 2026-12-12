package com.aii.player.data.model

import kotlin.math.ln
import kotlin.random.Random

/**
 * Weighted random shuffle (Efraimidis-Spirakis exponential sampling without replacement)
 * that biases tracks/videos unheard for >= 2 days (48 hours) to appear near the top with
 * high probability while keeping songs and videos strictly separate from each other and
 * from the main library order.
 */
object SmartShuffleEngine {

    const val ONE_DAY_MS = 24L * 60L * 60L * 1000L
    const val TWO_DAYS_MS = 48L * 60L * 60L * 1000L

    private const val WEIGHT_UNHEARD_2_DAYS_PLUS = 8.0
    private const val WEIGHT_UNHEARD_1_TO_2_DAYS = 2.0
    private const val WEIGHT_RECENT = 1.0

    fun <T> shuffleWeighted(
        items: List<T>,
        lastPlayedByKey: Map<String, Long>,
        nowMs: Long = System.currentTimeMillis(),
        random: Random = Random.Default,
        keySelector: (T) -> String
    ): List<T> {
        if (items.size <= 1) return items
        return items
            .map { item ->
                val lastPlayed = lastPlayedByKey[keySelector(item)] ?: 0L
                val weight = computeWeight(lastPlayed, nowMs)
                // Draw U in (0, 1); key = -ln(U) / weight -> smaller key ranks earlier (higher weight => top)
                val u = random.nextDouble().coerceIn(1e-12, 1.0 - 1e-12)
                val priority = -ln(u) / weight
                priority to item
            }
            .sortedBy { it.first }
            .map { it.second }
    }

    internal fun computeWeight(lastPlayedAtMs: Long, nowMs: Long): Double {
        if (lastPlayedAtMs <= 0L) return WEIGHT_UNHEARD_2_DAYS_PLUS
        val elapsed = (nowMs - lastPlayedAtMs).coerceAtLeast(0L)
        return when {
            elapsed >= TWO_DAYS_MS -> WEIGHT_UNHEARD_2_DAYS_PLUS
            elapsed >= ONE_DAY_MS -> WEIGHT_UNHEARD_1_TO_2_DAYS
            else -> WEIGHT_RECENT
        }
    }
}
