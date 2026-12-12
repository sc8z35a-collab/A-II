package com.aii.player.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aii.player.data.model.formatCompactDuration
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.VideoRed
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * High-resolution 3-tier thumbnail engine tuned for POCO F7 (446 PPI 1.5K AMOLED / 120FPS / Android 17):
 * - Strict per-URI cache keys (never collides on shared Download/ folder albumId)
 * - Full-color ARGB_8888 decoding: 288-512px for crisp list tiles, 1024-1600px for fullscreen NowPlaying
 * - Complete multi-source cascade:
 *   - Audio: MediaMetadataRetriever embeddedPicture (full native cover art) -> MediaStore loadThumbnail -> paired video fallback
 *   - Video: Embedded cover art / MediaMetadataRetriever HD keyframe (with black intro frame avoidance) <-> MediaStore loadThumbnail
 * - L1: 48MB ImageBitmap memory LruCache (0ms hit)
 * - L2: High-quality WebP disk cache (thumbs_v3, Q90/Q92, <2ms hit)
 * - L3: 4-worker bounded IO pool with instant cancellation on off-screen scroll
 */
object FastThumbnailEngine {

    private const val LIST_SHORT_EDGE_PX = 288
    private const val LIST_MAX_EDGE_PX = 512
    private const val LIST_MIN_ACCEPTABLE_PX = 200

    private const val LARGE_SHORT_EDGE_PX = 1024
    private const val LARGE_MAX_EDGE_PX = 1600

    private const val CACHE_DIR_NAME = "thumbs_v3"
    private const val LEGACY_CACHE_DIR_NAME = "thumbs_v2"

    private val memoryCache = object : LruCache<String, ImageBitmap>(48 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            // ARGB_8888 footprint in KB (4 bytes per pixel)
            return ((value.width.toLong() * value.height.toLong() * 4L) / 1024L)
                .toInt()
                .coerceAtLeast(1)
        }
    }

    // Track URIs confirmed to have no artwork across all decoders (cleared on pull-to-refresh)
    private val missingKeys = ConcurrentHashMap.newKeySet<String>()
    private val legacyCleaned = AtomicBoolean(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val decodeDispatcher = Dispatchers.IO.limitedParallelism(4)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val prefetchDispatcher = Dispatchers.IO.limitedParallelism(2)

    private val prefetchScope = CoroutineScope(SupervisorJob() + prefetchDispatcher)

    private val scalePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /**
     * Strictly keys thumbnails by media URI (never by folder-shared albumId) so tracks in
     * Download/ or untagged directories never collide or poison each other's negative cache.
     */
    fun makeKey(
        uriString: String,
        albumId: Long?,
        isVideo: Boolean,
        large: Boolean,
        fallbackUriString: String? = null
    ): String {
        val tier = if (large) "L" else "S"
        val kind = if (isVideo) "v" else "a"
        val fb = if (!fallbackUriString.isNullOrBlank() && fallbackUriString != uriString) {
            "|fb:$fallbackUriString"
        } else {
            ""
        }
        return "u:$tier:$kind:$uriString$fb"
    }

    fun peekMemory(key: String): ImageBitmap? = memoryCache.get(key)

    fun isKnownMissing(key: String): Boolean = key in missingKeys

    fun clearNegativeCache() {
        missingKeys.clear()
    }

    /**
     * Purges all L1 RAM, L2 WebP disk cache, and negative cache entries associated with
     * deleted device media URIs (and any optional extra paired-fallback keys).
     */
    fun evictUris(
        context: Context,
        uris: Collection<String>,
        extraKeys: Collection<String> = emptyList()
    ) {
        if (uris.isEmpty() && extraKeys.isEmpty()) return
        val uriSet = uris.filterTo(HashSet()) { it.isNotBlank() }
        val keysToDelete = LinkedHashSet<String>(extraKeys)

        for (uri in uriSet) {
            keysToDelete.add(makeKey(uri, albumId = null, isVideo = true, large = false))
            keysToDelete.add(makeKey(uri, albumId = null, isVideo = true, large = true))
            keysToDelete.add(makeKey(uri, albumId = null, isVideo = false, large = false))
            keysToDelete.add(makeKey(uri, albumId = null, isVideo = false, large = true))
        }

        // Purge matching L1 memory cache entries (including any paired |fb:<videoUri> keys)
        for (key in memoryCache.snapshot().keys) {
            if (key in keysToDelete || uriSet.any { key.contains(it) }) {
                memoryCache.remove(key)
                keysToDelete.add(key)
            }
        }

        // Purge matching negative cache entries
        missingKeys.removeIf { key -> key in keysToDelete || uriSet.any { key.contains(it) } }

        // Purge matching L2 WebP disk cache files
        val appContext = context.applicationContext
        for (key in keysToDelete) {
            runCatching {
                val file = diskCacheFile(appContext, key)
                if (file.exists()) file.delete()
            }
        }
    }

    suspend fun load(
        context: Context,
        key: String,
        uriString: String,
        albumId: Long?,
        isVideo: Boolean,
        large: Boolean,
        fallbackUriString: String? = null
    ): ImageBitmap? {
        memoryCache.get(key)?.let { return it }
        if (key in missingKeys) return null

        return withContext(decodeDispatcher) {
            ensureActive()
            memoryCache.get(key)?.let { return@withContext it }

            cleanupLegacyCacheOnce(context)

            val targetShortEdge = if (large) LARGE_SHORT_EDGE_PX else LIST_SHORT_EDGE_PX
            val maxEdge = if (large) LARGE_MAX_EDGE_PX else LIST_MAX_EDGE_PX
            val cacheFile = diskCacheFile(context, key)

            // Tier L2: High-resolution WebP disk cache (<2ms)
            if (cacheFile.exists() && cacheFile.length() > 0L) {
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val fromDisk = runCatching {
                    BitmapFactory.decodeFile(cacheFile.absolutePath, opts)
                }.getOrNull()
                if (fromDisk != null) {
                    val img = fromDisk.asImageBitmap()
                    memoryCache.put(key, img)
                    return@withContext img
                }
            }

            ensureActive()

            // Tier L3: Complete high-resolution multi-source decode
            var raw = if (isVideo) {
                decodeVideoArtwork(context, uriString, targetShortEdge, maxEdge, large)
            } else {
                decodeAudioArtwork(context, uriString, targetShortEdge, maxEdge)
            }

            // Paired track fallback: if an audio file has no art, render its linked video's HD frame
            if (raw == null && !isVideo && !fallbackUriString.isNullOrBlank()) {
                ensureActive()
                raw = decodeVideoArtwork(context, fallbackUriString, targetShortEdge, maxEdge, large)
            }

            ensureActive()
            if (raw == null) {
                missingKeys.add(key)
                return@withContext null
            }

            val crisp = scaleHighQuality(raw, targetShortEdge, maxEdge)
            if (crisp !== raw) {
                raw.recycle()
            }

            saveWebpToDisk(crisp, cacheFile, quality = if (large) 92 else 90)

            val imageBitmap = crisp.asImageBitmap()
            memoryCache.put(key, imageBitmap)
            imageBitmap
        }
    }

    fun prefetchListThumbnails(
        context: Context,
        items: List<PrefetchTarget>
    ) {
        val appContext = context.applicationContext
        prefetchScope.launch {
            for (item in items) {
                val key = makeKey(
                    uriString = item.uriString,
                    albumId = item.albumId,
                    isVideo = item.isVideo,
                    large = false,
                    fallbackUriString = item.fallbackUriString
                )
                if (memoryCache.get(key) != null || key in missingKeys) continue
                try {
                    load(
                        context = appContext,
                        key = key,
                        uriString = item.uriString,
                        albumId = item.albumId,
                        isVideo = item.isVideo,
                        large = false,
                        fallbackUriString = item.fallbackUriString
                    )
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    // Best-effort prefetch
                }
            }
        }
    }

    data class PrefetchTarget(
        val uriString: String,
        val albumId: Long?,
        val isVideo: Boolean,
        val fallbackUriString: String? = null
    )

    private fun decodeAudioArtwork(
        context: Context,
        uriString: String,
        targetShortEdge: Int,
        maxEdge: Int
    ): Bitmap? {
        val uri = Uri.parse(uriString)

        // 1. Direct full-resolution embedded cover art (ID3 APIC / FLAC PICTURE / MP4 covr / Opus)
        extractEmbeddedArt(context, uri, targetShortEdge, maxEdge)?.let { return it }

        // 2. Platform MediaStore thumbnail (also picks up sibling folder cover.jpg / albumart.jpg)
        return runCatching {
            context.contentResolver.loadThumbnail(uri, Size(maxEdge, maxEdge), null)
        }.getOrNull()
    }

    private fun decodeVideoArtwork(
        context: Context,
        uriString: String,
        targetShortEdge: Int,
        maxEdge: Int,
        large: Boolean
    ): Bitmap? {
        val uri = Uri.parse(uriString)
        var mediaStoreFallback: Bitmap? = null

        // For list tiles, try fast platform thumbnail first if it is crisp and non-black
        if (!large) {
            val fastThumb = runCatching {
                context.contentResolver.loadThumbnail(uri, Size(maxEdge, maxEdge), null)
            }.getOrNull()
            if (fastThumb != null) {
                val minSide = minOf(fastThumb.width, fastThumb.height)
                if (minSide >= LIST_MIN_ACCEPTABLE_PX && !isMostlyDarkFrame(fastThumb)) {
                    return fastThumb
                }
                mediaStoreFallback = fastThumb
            }
        }

        // High-resolution MediaMetadataRetriever extraction (embedded cover art or crisp keyframe)
        val retrieverFrame = extractVideoViaRetriever(context, uri, targetShortEdge, maxEdge)
        if (retrieverFrame != null) {
            mediaStoreFallback?.recycle()
            return retrieverFrame
        }

        if (mediaStoreFallback != null) {
            return mediaStoreFallback
        }

        // Final fallback for large tier if MediaMetadataRetriever couldn't decode container
        return runCatching {
            context.contentResolver.loadThumbnail(uri, Size(maxEdge, maxEdge), null)
        }.getOrNull()
    }

    private fun extractEmbeddedArt(
        context: Context,
        uri: Uri,
        targetShortEdge: Int,
        maxEdge: Int
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (!setRetrieverSource(context, retriever, uri)) return null
            val bytes = retriever.embeddedPicture ?: return null
            decodeBytesHighQuality(bytes, targetShortEdge, maxEdge)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun extractVideoViaRetriever(
        context: Context,
        uri: Uri,
        targetShortEdge: Int,
        maxEdge: Int
    ): Bitmap? {
        val retriever = MediaMetadataRetriever()
        return try {
            if (!setRetrieverSource(context, retriever, uri)) return null

            // Prefer full-res embedded cover art when present (e.g. music videos with embedded artwork)
            retriever.embeddedPicture?.let { artBytes ->
                decodeBytesHighQuality(artBytes, targetShortEdge, maxEdge)?.let { return it }
            }

            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()
                ?.coerceAtLeast(0L)
                ?: 0L

            val primaryTimeUs = when {
                durationMs >= 15_000L -> minOf(durationMs / 10L, 10_000L) * 1_000L
                durationMs >= 2_500L -> 1_000_000L
                else -> 0L
            }

            val primary = decodeRetrieverFrame(retriever, primaryTimeUs, maxEdge)
            if (primary != null) {
                // Skip black fade-in intros by sampling 25% into the video when primary frame is dark
                if (durationMs >= 6_000L && isMostlyDarkFrame(primary)) {
                    val altTimeUs = (durationMs / 4L) * 1_000L
                    val alt = decodeRetrieverFrame(retriever, altTimeUs, maxEdge)
                    if (alt != null && !isMostlyDarkFrame(alt)) {
                        primary.recycle()
                        return alt
                    }
                    alt?.recycle()
                }
                return primary
            }

            // Fallback to first decodable keyframe
            decodeRetrieverFrame(retriever, -1L, maxEdge)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun setRetrieverSource(
        context: Context,
        retriever: MediaMetadataRetriever,
        uri: Uri
    ): Boolean {
        val directOk = runCatching {
            retriever.setDataSource(context, uri)
            true
        }.getOrDefault(false)
        if (directOk) return true

        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                retriever.setDataSource(pfd.fileDescriptor)
                true
            } ?: false
        }.getOrDefault(false)
    }

    private fun decodeRetrieverFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        maxEdge: Int
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            val scaled = runCatching {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    maxEdge,
                    maxEdge
                )
            }.getOrNull()
            if (scaled != null) return scaled
        }
        return runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }.getOrNull()
    }

    private fun decodeBytesHighQuality(
        bytes: ByteArray,
        targetShortEdge: Int,
        maxEdge: Int
    ): Bitmap? {
        if (bytes.isEmpty()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val srcW = bounds.outWidth
        val srcH = bounds.outHeight
        if (srcW <= 0 || srcH <= 0) return null

        var sampleSize = 1
        while (
            minOf(srcW / (sampleSize * 2), srcH / (sampleSize * 2)) >= targetShortEdge &&
            maxOf(srcW / (sampleSize * 2), srcH / (sampleSize * 2)) >= maxEdge
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }
        return runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }.getOrNull()
    }

    private fun isMostlyDarkFrame(bitmap: Bitmap): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && bitmap.config == Bitmap.Config.HARDWARE) {
            return false
        }
        val w = bitmap.width
        val h = bitmap.height
        if (w < 4 || h < 4) return false

        var sumLuma = 0
        var samples = 0
        val xs = intArrayOf(w / 4, w / 2, (w * 3) / 4)
        val ys = intArrayOf(h / 4, h / 2, (h * 3) / 4)
        for (y in ys) {
            for (x in xs) {
                val px = bitmap.getPixel(x, y)
                val luma = (AndroidColor.red(px) * 77 + AndroidColor.green(px) * 150 + AndroidColor.blue(px) * 29) shr 8
                sumLuma += luma
                samples++
            }
        }
        return samples > 0 && (sumLuma / samples) < 14
    }

    private fun scaleHighQuality(source: Bitmap, targetShortEdge: Int, maxEdge: Int): Bitmap {
        val swSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: source
        } else {
            source
        }

        val srcW = swSource.width.coerceAtLeast(1)
        val srcH = swSource.height.coerceAtLeast(1)
        val scaleByShort = targetShortEdge.toFloat() / minOf(srcW, srcH).toFloat()
        val scaleByMax = maxEdge.toFloat() / maxOf(srcW, srcH).toFloat()
        val scale = minOf(1f, minOf(scaleByShort, scaleByMax))

        val dstW = (srcW * scale).toInt().coerceAtLeast(1)
        val dstH = (srcH * scale).toInt().coerceAtLeast(1)

        if (swSource.config == Bitmap.Config.ARGB_8888 && dstW == srcW && dstH == srcH) {
            return swSource
        }

        val out = Bitmap.createBitmap(dstW, dstH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawBitmap(
            swSource,
            Rect(0, 0, srcW, srcH),
            Rect(0, 0, dstW, dstH),
            scalePaint
        )
        if (swSource !== source) {
            swSource.recycle()
        }
        return out
    }

    private fun cleanupLegacyCacheOnce(context: Context) {
        if (legacyCleaned.compareAndSet(false, true)) {
            runCatching {
                val oldDir = File(context.cacheDir, LEGACY_CACHE_DIR_NAME)
                if (oldDir.exists()) oldDir.deleteRecursively()
            }
        }
    }

    private fun diskCacheFile(context: Context, key: String): File {
        val dir = File(context.cacheDir, CACHE_DIR_NAME)
        if (!dir.exists()) dir.mkdirs()
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(key.toByteArray())
            .take(16)
            .joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.webp")
    }

    private fun saveWebpToDisk(bitmap: Bitmap, dest: File, quality: Int) {
        runCatching {
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            val tmp = File(dest.parentFile, "${dest.name}.tmp")
            FileOutputStream(tmp).use { out ->
                bitmap.compress(format, quality, out)
            }
            tmp.renameTo(dest)
        }
    }
}

private val PlaceholderBgAudio = Color(0xFF000000)
private val PlaceholderBgVideo = Color(0xFF000000)

@Composable
fun MediaThumbnail(
    uriString: String?,
    albumId: Long? = null,
    isVideo: Boolean = false,
    size: Dp = 52.dp,
    cornerRadius: Dp = 10.dp,
    highResolution: Boolean = false,
    fallbackUriString: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cacheKey = remember(uriString, albumId, isVideo, highResolution, fallbackUriString) {
        if (uriString.isNullOrBlank()) ""
        else FastThumbnailEngine.makeKey(uriString, albumId, isVideo, highResolution, fallbackUriString)
    }
    val previewKey = remember(uriString, albumId, isVideo, highResolution, fallbackUriString) {
        if (!highResolution || uriString.isNullOrBlank()) ""
        else FastThumbnailEngine.makeKey(uriString, albumId, isVideo, large = false, fallbackUriString = fallbackUriString)
    }

    val initialFromMemory = remember(cacheKey, previewKey) {
        if (cacheKey.isEmpty()) null
        else FastThumbnailEngine.peekMemory(cacheKey)
            ?: previewKey.takeIf { it.isNotEmpty() }?.let { FastThumbnailEngine.peekMemory(it) }
    }
    val hasExactInMemory = remember(cacheKey) {
        cacheKey.isNotEmpty() && FastThumbnailEngine.peekMemory(cacheKey) != null
    }

    var imageBitmap by remember(cacheKey) { mutableStateOf(initialFromMemory) }
    var loadedAsynchronously by remember(cacheKey) { mutableStateOf(false) }

    LaunchedEffect(cacheKey) {
        if (hasExactInMemory || cacheKey.isEmpty() || uriString.isNullOrBlank()) return@LaunchedEffect
        if (FastThumbnailEngine.isKnownMissing(cacheKey)) return@LaunchedEffect
        val loaded = FastThumbnailEngine.load(
            context = context,
            key = cacheKey,
            uriString = uriString,
            albumId = albumId,
            isVideo = isVideo,
            large = highResolution,
            fallbackUriString = fallbackUriString
        )
        if (loaded != null) {
            if (imageBitmap == null) {
                loadedAsynchronously = true
            }
            imageBitmap = loaded
        }
    }

    val imageAlpha by animateFloatAsState(
        targetValue = if (imageBitmap != null) 1f else 0f,
        animationSpec = if (loadedAsynchronously) tween(durationMillis = 120) else tween(durationMillis = 0),
        label = "thumbAlpha"
    )

    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(if (isVideo) PlaceholderBgVideo else PlaceholderBgAudio)
            .border(0.5.dp, SurfaceHairline, shape),
        contentAlignment = Alignment.Center
    ) {
        val img = imageBitmap
        if (img != null) {
            Image(
                bitmap = img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = imageAlpha }
            )
        } else {
            Icon(
                imageVector = if (isVideo) Icons.Rounded.PlayCircle else Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = if (isVideo) VideoRed else SongBlue,
                modifier = Modifier.size(size * 0.44f)
            )
        }
    }
}

fun formatDurationMs(ms: Long): String = formatCompactDuration(ms)
