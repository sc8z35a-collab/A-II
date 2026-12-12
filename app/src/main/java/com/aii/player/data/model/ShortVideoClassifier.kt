package com.aii.player.data.model

/**
 * Classifies vertical Short videos strictly by display aspect ratio (close to 9:16 = 0.5625)
 * and partitions video lists so landscape/standard videos appear on top and Short videos
 * are grouped cleanly underneath.
 */
object ShortVideoClassifier {

    // Standard 9:16 is 0.5625; accept vertical ratios closely matching Shorts (9:21.5 .. 2:3),
    // strictly excluding square (1:1), 4:5 (0.80), 3:4 (0.75), and all landscape (>= 1.0) videos.
    const val MIN_SHORT_ASPECT_RATIO = 0.42f
    const val MAX_SHORT_ASPECT_RATIO = 0.68f

    /**
     * Resolves display dimensions after applying MediaStore video rotation metadata (90/270 swaps W/H).
     */
    fun effectiveDimensions(rawWidth: Int, rawHeight: Int, orientationDegrees: Int): Pair<Int, Int> {
        val normalized = ((orientationDegrees % 360) + 360) % 360
        return if (normalized == 90 || normalized == 270) {
            rawHeight to rawWidth
        } else {
            rawWidth to rawHeight
        }
    }

    fun isShortAspectRatio(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val ratio = width.toFloat() / height.toFloat()
        return ratio in MIN_SHORT_ASPECT_RATIO..MAX_SHORT_ASPECT_RATIO
    }

    fun isShortVideo(video: VideoItem): Boolean = isShortAspectRatio(video.width, video.height)

    /**
     * Partitions [videos] into:
     * - first: standard / horizontal videos (displayed at the top)
     * - second: vertical Short videos (grouped cleanly underneath)
     * Preserves relative ordering within each group.
     */
    fun partitionLandscapeFirst(videos: List<VideoItem>): Pair<List<VideoItem>, List<VideoItem>> {
        val standard = ArrayList<VideoItem>(videos.size)
        val shorts = ArrayList<VideoItem>()
        for (v in videos) {
            if (isShortVideo(v)) {
                shorts += v
            } else {
                standard += v
            }
        }
        return standard to shorts
    }

    fun orderLandscapeFirst(videos: List<VideoItem>): List<VideoItem> {
        val (standard, shorts) = partitionLandscapeFirst(videos)
        return standard + shorts
    }
}
