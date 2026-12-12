package com.aii.player

import com.aii.player.data.model.SmartShuffleEngine
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartShuffleEngineTest {

    @Test
    fun shuffleWeighted_preservesExactElementSetWithoutMixing() {
        val songs = (1..20).map { "song:$it" }
        val now = 1_750_000_000_000L
        val history = (1..10).associate { "song:$it" to (now - 1_000L) }

        val shuffled = SmartShuffleEngine.shuffleWeighted(
            items = songs,
            lastPlayedByKey = history,
            nowMs = now,
            random = Random(42)
        ) { it }

        assertEquals(songs.size, shuffled.size)
        assertEquals(songs.toSet(), shuffled.toSet())
    }

    @Test
    fun shuffleWeighted_biasesTracksUnheardTwoDaysOrMoreToTopWithHighProbability() {
        val now = 1_750_000_000_000L
        val staleItems = (1..10).map { "stale:$it" }
        val recentItems = (1..10).map { "recent:$it" }
        val allItems = staleItems + recentItems

        val history = buildMap {
            // Stale items: half never played, half played 3 days ago
            staleItems.forEachIndexed { idx, key ->
                if (idx % 2 == 0) put(key, now - (3L * SmartShuffleEngine.ONE_DAY_MS))
            }
            // Recent items: played 1 hour ago
            recentItems.forEach { key ->
                put(key, now - (60L * 60L * 1000L))
            }
        }

        val rng = Random(2026)
        var staleAtTopOne = 0
        var staleInTopFiveTotal = 0
        val trials = 500

        repeat(trials) {
            val shuffled = SmartShuffleEngine.shuffleWeighted(
                items = allItems,
                lastPlayedByKey = history,
                nowMs = now,
                random = rng
            ) { it }

            if (shuffled.first().startsWith("stale:")) staleAtTopOne++
            staleInTopFiveTotal += shuffled.take(5).count { it.startsWith("stale:") }
        }

        val topOneRate = staleAtTopOne.toDouble() / trials.toDouble()
        val topFiveRate = staleInTopFiveTotal.toDouble() / (trials * 5).toDouble()

        // Theoretical rate for 8:1 weight ratio with 10 vs 10 items is ~88.9% at #1
        assertTrue("Expected >75% stale items at #1, got $topOneRate", topOneRate > 0.75)
        assertTrue("Expected >75% stale items in top 5, got $topFiveRate", topFiveRate > 0.75)
    }
}
