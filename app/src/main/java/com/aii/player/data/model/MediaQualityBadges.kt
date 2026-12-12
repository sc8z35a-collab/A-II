package com.aii.player.data.model

import android.content.Context
import android.media.AudioFormat
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Immutable
data class MediaQualityBadges(
    val isHiRes: Boolean = false,
    val isHiAudio: Boolean = false
) {
    val hasAny: Boolean get() = isHiRes || isHiAudio
}

/**
 * Evaluates live video resolution & audio quality badges:
 * - HI RES: video resolution >= 2K (long edge >= 2048px OR short edge >= 1440px)
 * - HI AUDIO: audio bitrate >= 270 kbps (270,000 bps), verified from explicit container bitrate,
 *   computed uncompressed PCM rate (sampleRate * channels * bitDepth >= 270 kbps), or packet sampling.
 *   Never blindly grants HI AUDIO to low-rate lossless files (e.g. 8 kHz mono WAV/FLAC).
 */
@OptIn(UnstableApi::class)
object MediaQualityClassifier {

    const val HI_RES_MIN_LONG_EDGE_PX: Int = 2048
    const val HI_RES_MIN_SHORT_EDGE_PX: Int = 1440
    const val HI_AUDIO_MIN_BITRATE_BPS: Int = 270_000

    private val LOSSLESS_AUDIO_MIMES = setOf(
        "audio/flac",
        "audio/alac",
        "audio/wav",
        "audio/x-wav",
        "audio/wavpack",
        "audio/true-hd",
        "audio/vnd.dts.hd"
    )

    fun isHiResResolution(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val longEdge = maxOf(width, height)
        val shortEdge = minOf(width, height)
        return longEdge >= HI_RES_MIN_LONG_EDGE_PX || shortEdge >= HI_RES_MIN_SHORT_EDGE_PX
    }

    fun computeUncompressedPcmBitrateBps(
        sampleRateHz: Int,
        channelCount: Int,
        pcmEncoding: Int = Format.NO_VALUE
    ): Long {
        if (sampleRateHz <= 0 || channelCount <= 0) return 0L
        val bits = when (pcmEncoding) {
            C.ENCODING_PCM_8BIT -> 8L
            C.ENCODING_PCM_16BIT -> 16L
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24L
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32L
            else -> 16L
        }
        return sampleRateHz.toLong() * channelCount.toLong() * bits
    }

    fun isHiAudioBitrate(
        bitrateBps: Int,
        averageBitrateBps: Int = Format.NO_VALUE,
        peakBitrateBps: Int = Format.NO_VALUE,
        mimeType: String? = null,
        sampleRateHz: Int = Format.NO_VALUE,
        channelCount: Int = Format.NO_VALUE,
        pcmEncoding: Int = Format.NO_VALUE
    ): Boolean {
        val reported = maxOf(
            if (bitrateBps > 0) bitrateBps else 0,
            if (averageBitrateBps > 0) averageBitrateBps else 0,
            if (peakBitrateBps > 0) peakBitrateBps else 0
        )
        if (reported >= HI_AUDIO_MIN_BITRATE_BPS) return true
        if (reported > 0) return false

        val normMime = mimeType?.trim()?.lowercase().orEmpty()
        if (normMime == "audio/raw" || normMime in LOSSLESS_AUDIO_MIMES) {
            val computed = computeUncompressedPcmBitrateBps(sampleRateHz, channelCount, pcmEncoding)
            if (computed > 0L) {
                return computed >= HI_AUDIO_MIN_BITRATE_BPS
            }
        }
        return false
    }

    data class TrackInspection(
        val videoWidth: Int = 0,
        val videoHeight: Int = 0,
        val audioBitrateBps: Int = 0,
        val audioAverageBitrateBps: Int = 0,
        val audioPeakBitrateBps: Int = 0,
        val audioMimeType: String? = null,
        val audioSampleRateHz: Int = 0,
        val audioChannelCount: Int = 0,
        val audioPcmEncoding: Int = Format.NO_VALUE
    ) {
        val hasAudioBitrateInfo: Boolean
            get() {
                if (audioBitrateBps > 0 || audioAverageBitrateBps > 0 || audioPeakBitrateBps > 0) {
                    return true
                }
                val normMime = audioMimeType?.trim()?.lowercase().orEmpty()
                return (normMime == "audio/raw" || normMime in LOSSLESS_AUDIO_MIMES) &&
                    audioSampleRateHz > 0 &&
                    audioChannelCount > 0
            }

        fun toBadges(fallbackWidth: Int = 0, fallbackHeight: Int = 0): MediaQualityBadges {
            val w = if (videoWidth > 0) videoWidth else fallbackWidth
            val h = if (videoHeight > 0) videoHeight else fallbackHeight
            return MediaQualityBadges(
                isHiRes = isHiResResolution(w, h),
                isHiAudio = isHiAudioBitrate(
                    bitrateBps = audioBitrateBps,
                    averageBitrateBps = audioAverageBitrateBps,
                    peakBitrateBps = audioPeakBitrateBps,
                    mimeType = audioMimeType,
                    sampleRateHz = audioSampleRateHz,
                    channelCount = audioChannelCount,
                    pcmEncoding = audioPcmEncoding
                )
            )
        }
    }

    fun inspectTracks(tracks: Tracks): TrackInspection {
        var videoW = 0
        var videoH = 0
        var audioBitrate = 0
        var audioAvgBitrate = 0
        var audioPeakBitrate = 0
        var audioMime: String? = null
        var audioSampleRate = 0
        var audioChannels = 0
        var audioPcmEnc = Format.NO_VALUE

        for (group in tracks.groups) {
            if (!group.isSelected) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val fmt = group.getTrackFormat(i)
                when (group.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        if (fmt.width > 0 && fmt.height > 0) {
                            videoW = fmt.width
                            videoH = fmt.height
                        }
                    }
                    C.TRACK_TYPE_AUDIO -> {
                        if (fmt.bitrate > 0) audioBitrate = fmt.bitrate
                        if (fmt.averageBitrate > 0) audioAvgBitrate = fmt.averageBitrate
                        if (fmt.peakBitrate > 0) audioPeakBitrate = fmt.peakBitrate
                        audioMime = fmt.sampleMimeType ?: fmt.containerMimeType
                        if (fmt.sampleRate > 0) audioSampleRate = fmt.sampleRate
                        if (fmt.channelCount > 0) audioChannels = fmt.channelCount
                        audioPcmEnc = fmt.pcmEncoding
                    }
                }
            }
        }

        return TrackInspection(
            videoWidth = videoW,
            videoHeight = videoH,
            audioBitrateBps = audioBitrate,
            audioAverageBitrateBps = audioAvgBitrate,
            audioPeakBitrateBps = audioPeakBitrate,
            audioMimeType = audioMime,
            audioSampleRateHz = audioSampleRate,
            audioChannelCount = audioChannels,
            audioPcmEncoding = audioPcmEnc
        )
    }

    /**
     * Background probe for containers whose header omits explicit audio bitrate metadata.
     * Reads KEY_BIT_RATE, computes uncompressed PCM rate from real sampleRate/channels/encoding
     * for lossless formats, or samples up to ~2s of compressed packets.
     */
    suspend fun probeAudioBitrateBps(context: Context, uriString: String): Int = withContext(Dispatchers.IO) {
        if (uriString.isBlank()) return@withContext 0
        val extractor = MediaExtractor()
        try {
            val uri = Uri.parse(uriString)
            val opened = runCatching {
                extractor.setDataSource(context.applicationContext, uri, null)
                true
            }.getOrDefault(false) || runCatching {
                context.applicationContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    extractor.setDataSource(pfd.fileDescriptor)
                    true
                } ?: false
            }.getOrDefault(false)
            if (!opened) return@withContext 0

            var audioTrackIndex = -1
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    audioFormat = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || audioFormat == null) return@withContext 0

            if (audioFormat.containsKey(MediaFormat.KEY_BIT_RATE)) {
                val br = audioFormat.getInteger(MediaFormat.KEY_BIT_RATE)
                if (br > 0) return@withContext br
            }

            val mime = audioFormat.getString(MediaFormat.KEY_MIME)?.lowercase().orEmpty()
            if (mime == "audio/raw" || mime in LOSSLESS_AUDIO_MIMES) {
                val sr = if (audioFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                    audioFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else {
                    0
                }
                val ch = if (audioFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                    audioFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else {
                    0
                }
                val enc = if (audioFormat.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                    when (audioFormat.getInteger(MediaFormat.KEY_PCM_ENCODING)) {
                        AudioFormat.ENCODING_PCM_8BIT -> C.ENCODING_PCM_8BIT
                        AudioFormat.ENCODING_PCM_24BIT_PACKED -> C.ENCODING_PCM_24BIT
                        AudioFormat.ENCODING_PCM_32BIT -> C.ENCODING_PCM_32BIT
                        AudioFormat.ENCODING_PCM_FLOAT -> C.ENCODING_PCM_FLOAT
                        else -> C.ENCODING_PCM_16BIT
                    }
                } else {
                    C.ENCODING_PCM_16BIT
                }
                val computed = computeUncompressedPcmBitrateBps(sr, ch, enc)
                if (computed > 0L) {
                    return@withContext computed.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                }
            }

            extractor.selectTrack(audioTrackIndex)
            var firstPtsUs = -1L
            var lastPtsUs = -1L
            var totalBytes = 0L
            var packets = 0
            while (packets < 160) {
                val size = extractor.sampleSize
                val ptsUs = extractor.sampleTime
                if (size < 0 || ptsUs < 0L) break
                if (firstPtsUs < 0L) firstPtsUs = ptsUs
                lastPtsUs = ptsUs
                totalBytes += size
                packets++
                if (lastPtsUs - firstPtsUs >= 2_000_000L && packets >= 20) break
                if (!extractor.advance()) break
            }

            val spanUs = lastPtsUs - firstPtsUs
            if (spanUs > 200_000L && totalBytes > 0L) {
                ((totalBytes * 8L * 1_000_000L) / spanUs).toInt().coerceAtLeast(0)
            } else {
                0
            }
        } catch (_: Throwable) {
            0
        } finally {
            runCatching { extractor.release() }
        }
    }
}
