package com.aii.player.data.model

import kotlin.math.abs

data class LinkCandidate<T>(
    val item: T,
    val score: Int,
    val isRecommended: Boolean,
    val durationDeltaMs: Long
)

/**
 * Ranks Audio <-> Video link candidates by title similarity and duration proximity
 * so the matching song/MV appears immediately at the top of the link UI.
 */
object SmartLinkMatcher {

    private val NOISE_REGEX = Regex(
        """(\[.*?]|\(.*?\)|【.*?】|（.*?）|\b(mv|pv|official|music\s*video|lyric\s*video|audio|full|ver\.?|hd|4k|1080p|720p)\b)""",
        RegexOption.IGNORE_CASE
    )
    private val SPLIT_REGEX = Regex("""[\s\-_./|・,:;!?'"　]+""")

    fun rankVideosForAudio(
        audio: AudioItem,
        videos: List<VideoItem>,
        query: String = ""
    ): List<LinkCandidate<VideoItem>> {
        val audioTokens = tokenize(audio.title + " " + audio.artist)
        val audioNorm = normalize(audio.title)

        return videos
            .asSequence()
            .filter { video ->
                query.isBlank() ||
                    video.title.contains(query, ignoreCase = true) ||
                    video.displayName.contains(query, ignoreCase = true)
            }
            .map { video ->
                val videoNorm = normalize(video.title)
                val videoTokens = tokenize(video.title + " " + video.displayName)
                val score = computeScore(
                    normA = audioNorm,
                    tokensA = audioTokens,
                    durationA = audio.durationMs,
                    normB = videoNorm,
                    tokensB = videoTokens,
                    durationB = video.durationMs
                )
                LinkCandidate(
                    item = video,
                    score = score,
                    isRecommended = score >= 45,
                    durationDeltaMs = video.durationMs - audio.durationMs
                )
            }
            .sortedWith(
                compareByDescending<LinkCandidate<VideoItem>> { it.score }
                    .thenBy { abs(it.durationDeltaMs) }
            )
            .toList()
    }

    fun rankAudiosForVideo(
        video: VideoItem,
        audios: List<AudioItem>,
        query: String = ""
    ): List<LinkCandidate<AudioItem>> {
        val videoTokens = tokenize(video.title + " " + video.displayName)
        val videoNorm = normalize(video.title)

        return audios
            .asSequence()
            .filter { audio ->
                query.isBlank() ||
                    audio.title.contains(query, ignoreCase = true) ||
                    audio.artist.contains(query, ignoreCase = true)
            }
            .map { audio ->
                val audioNorm = normalize(audio.title)
                val audioTokens = tokenize(audio.title + " " + audio.artist)
                val score = computeScore(
                    normA = videoNorm,
                    tokensA = videoTokens,
                    durationA = video.durationMs,
                    normB = audioNorm,
                    tokensB = audioTokens,
                    durationB = audio.durationMs
                )
                LinkCandidate(
                    item = audio,
                    score = score,
                    isRecommended = score >= 45,
                    durationDeltaMs = video.durationMs - audio.durationMs
                )
            }
            .sortedWith(
                compareByDescending<LinkCandidate<AudioItem>> { it.score }
                    .thenBy { abs(it.durationDeltaMs) }
            )
            .toList()
    }

    private fun computeScore(
        normA: String,
        tokensA: Set<String>,
        durationA: Long,
        normB: String,
        tokensB: Set<String>,
        durationB: Long
    ): Int {
        var score = 0
        if (normA.isNotEmpty() && normB.isNotEmpty()) {
            when {
                normA == normB -> score += 80
                normA.contains(normB) || normB.contains(normA) -> score += 55
            }
        }
        if (tokensA.isNotEmpty() && tokensB.isNotEmpty()) {
            val overlap = tokensA.intersect(tokensB).size
            val denom = minOf(tokensA.size, tokensB.size).coerceAtLeast(1)
            score += ((overlap.toFloat() / denom.toFloat()) * 40f).toInt()
        }
        if (durationA > 0L && durationB > 0L) {
            val diffSec = abs(durationA - durationB) / 1000L
            score += when {
                diffSec <= 2L -> 25
                diffSec <= 8L -> 18
                diffSec <= 20L -> 10
                diffSec <= 45L -> 4
                else -> 0
            }
        }
        return score
    }

    private fun normalize(raw: String): String {
        val withoutExt = raw.substringBeforeLast('.')
        return NOISE_REGEX.replace(withoutExt, " ")
            .lowercase()
            .replace(SPLIT_REGEX, "")
            .trim()
    }

    private fun tokenize(raw: String): Set<String> {
        val withoutExt = raw.substringBeforeLast('.')
        return NOISE_REGEX.replace(withoutExt, " ")
            .lowercase()
            .split(SPLIT_REGEX)
            .filter { it.length >= 2 }
            .toSet()
    }
}
