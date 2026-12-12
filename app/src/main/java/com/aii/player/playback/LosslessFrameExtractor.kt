package com.aii.player.playback

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.withContext

/**
 * Immutable snapshot captured synchronously on tap describing the exact video frame timestamp
 * and current zoom/pan viewport crop.
 */
data class FrameCaptureRequest(
    val videoUri: String,
    val title: String,
    val positionMs: Long,
    val zoomScale: Float = 1f,
    val panOffsetX: Float = 0f,
    val panOffsetY: Float = 0f,
    val stageWidthPx: Float = 0f,
    val stageHeightPx: Float = 0f,
    val videoBoxWidthPx: Float = 0f,
    val videoBoxHeightPx: Float = 0f
)

data class PixelCropRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int
)

data class FrameCaptureResult(
    val success: Boolean,
    val width: Int = 0,
    val height: Int = 0,
    val displayName: String? = null,
    val usedKeyframeFallback: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Native-resolution 8-bit ARGB_8888 PNG video frame extractor:
 * - Decodes directly from the source video at native coded resolution (never screen-scaled)
 *   via MediaMetadataRetriever OPTION_CLOSEST, transparently reporting [FrameCaptureResult.usedKeyframeFallback]
 *   if the decoder had to fall back to OPTION_CLOSEST_SYNC
 * - Applies exact inverse of Compose graphicsLayer zoom/pan to crop without rescaling
 * - Compresses as lossless 8-bit PNG into Pictures/A-II Player/ in the background
 *   (Note: Android Bitmap/PNG output is 8-bit per channel SDR; 10-bit HDR sources are tone-mapped to 8-bit)
 */
object LosslessFrameExtractor {

    @OptIn(ExperimentalCoroutinesApi::class)
    private val extractDispatcher = Dispatchers.IO.limitedParallelism(2)
    private val fileSequence = AtomicInteger(0)

    /**
     * Computes the exact native-frame pixel crop rectangle corresponding to the currently visible
     * viewport under Compose graphicsLayer scale (around center) + translation (panOffsetX/Y).
     */
    fun computeNativeCropRect(
        frameWidth: Int,
        frameHeight: Int,
        zoomScale: Float,
        panOffsetX: Float,
        panOffsetY: Float,
        stageWidthPx: Float,
        stageHeightPx: Float,
        videoBoxWidthPx: Float,
        videoBoxHeightPx: Float
    ): PixelCropRect {
        val safeW = frameWidth.coerceAtLeast(1)
        val safeH = frameHeight.coerceAtLeast(1)

        if (zoomScale <= 1.001f && abs(panOffsetX) < 0.5f && abs(panOffsetY) < 0.5f) {
            return PixelCropRect(0, 0, safeW, safeH)
        }
        if (stageWidthPx <= 1f || stageHeightPx <= 1f || videoBoxWidthPx <= 1f || videoBoxHeightPx <= 1f) {
            return PixelCropRect(0, 0, safeW, safeH)
        }

        val z = zoomScale.coerceAtLeast(1f).toDouble()
        val scaledVidW = videoBoxWidthPx.toDouble() * z
        val scaledVidH = videoBoxHeightPx.toDouble() * z
        val halfStageW = stageWidthPx.toDouble() * 0.5
        val halfStageH = stageHeightPx.toDouble() * 0.5

        val uLeft = (0.5 + (-halfStageW - panOffsetX.toDouble()) / scaledVidW).coerceIn(0.0, 1.0)
        val uRight = (0.5 + (halfStageW - panOffsetX.toDouble()) / scaledVidW).coerceIn(0.0, 1.0)
        val vTop = (0.5 + (-halfStageH - panOffsetY.toDouble()) / scaledVidH).coerceIn(0.0, 1.0)
        val vBottom = (0.5 + (halfStageH - panOffsetY.toDouble()) / scaledVidH).coerceIn(0.0, 1.0)

        if (uRight - uLeft < 1e-4 || vBottom - vTop < 1e-4) {
            return PixelCropRect(0, 0, safeW, safeH)
        }

        val left = (uLeft * safeW).roundToInt().coerceIn(0, safeW - 1)
        val top = (vTop * safeH).roundToInt().coerceIn(0, safeH - 1)
        val right = (uRight * safeW).roundToInt().coerceIn(left + 1, safeW)
        val bottom = (vBottom * safeH).roundToInt().coerceIn(top + 1, safeH)

        return PixelCropRect(
            left = left,
            top = top,
            width = right - left,
            height = bottom - top
        )
    }

    fun buildPngFileName(title: String, positionMs: Long, seq: Int): String {
        val sanitized = title
            .trim()
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_')
            .take(36)
            .ifBlank { "frame" }
        val totalSec = (positionMs.coerceAtLeast(0L)) / 1000L
        val msPart = (positionMs.coerceAtLeast(0L)) % 1000L
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        val ts = "${mins}m${secs.toString().padStart(2, '0')}s${msPart.toString().padStart(3, '0')}"
        return "AII_${sanitized}_${ts}_${seq}.png"
    }

    /**
     * Crops [decodedBitmap] to the viewport described by [request] without rescaling and
     * writes lossless 8-bit ARGB_8888 PNG bytes into [output]. Returns (width, height) on success.
     */
    internal fun cropAndCompressPng(
        decodedBitmap: Bitmap,
        request: FrameCaptureRequest,
        output: OutputStream
    ): Pair<Int, Int>? {
        var softwareBitmap: Bitmap? = null
        var croppedBitmap: Bitmap? = null
        return try {
            softwareBitmap = if (
                decodedBitmap.config == Bitmap.Config.HARDWARE ||
                decodedBitmap.config != Bitmap.Config.ARGB_8888
            ) {
                decodedBitmap.copy(Bitmap.Config.ARGB_8888, false) ?: decodedBitmap
            } else {
                decodedBitmap
            }

            val crop = computeNativeCropRect(
                frameWidth = softwareBitmap.width,
                frameHeight = softwareBitmap.height,
                zoomScale = request.zoomScale,
                panOffsetX = request.panOffsetX,
                panOffsetY = request.panOffsetY,
                stageWidthPx = request.stageWidthPx,
                stageHeightPx = request.stageHeightPx,
                videoBoxWidthPx = request.videoBoxWidthPx,
                videoBoxHeightPx = request.videoBoxHeightPx
            )

            val outputBitmap = if (
                crop.left == 0 &&
                crop.top == 0 &&
                crop.width == softwareBitmap.width &&
                crop.height == softwareBitmap.height
            ) {
                softwareBitmap
            } else {
                Bitmap.createBitmap(softwareBitmap, crop.left, crop.top, crop.width, crop.height).also {
                    croppedBitmap = it
                }
            }

            val ok = outputBitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            if (ok) outputBitmap.width to outputBitmap.height else null
        } finally {
            if (croppedBitmap != null && croppedBitmap !== softwareBitmap) {
                runCatching { croppedBitmap?.recycle() }
            }
            if (softwareBitmap != null && softwareBitmap !== decodedBitmap) {
                runCatching { softwareBitmap?.recycle() }
            }
        }
    }

    suspend fun extractAndSavePng(
        context: Context,
        request: FrameCaptureRequest
    ): FrameCaptureResult = withContext(extractDispatcher) {
        val appContext = context.applicationContext
        val retriever = MediaMetadataRetriever()
        var decodedBitmap: Bitmap? = null

        try {
            val uri = Uri.parse(request.videoUri)
            if (!setRetrieverSource(appContext, retriever, uri)) {
                return@withContext FrameCaptureResult(
                    success = false,
                    errorMessage = "動画を開けませんでした"
                )
            }

            val timeUs = request.positionMs.coerceAtLeast(0L) * 1_000L
            val decoded = decodeExactNativeFrame(retriever, timeUs)
                ?: return@withContext FrameCaptureResult(
                    success = false,
                    errorMessage = "フレームを取得できませんでした"
                )
            decodedBitmap = decoded.first
            val usedKeyframeFallback = decoded.second

            val fileName = buildPngFileName(
                title = request.title,
                positionMs = request.positionMs,
                seq = fileSequence.incrementAndGet()
            )
            val dims = saveLosslessPngToGallery(appContext, decodedBitmap, request, fileName)
                ?: return@withContext FrameCaptureResult(
                    success = false,
                    errorMessage = "PNGの保存に失敗しました"
                )

            FrameCaptureResult(
                success = true,
                width = dims.first,
                height = dims.second,
                displayName = fileName,
                usedKeyframeFallback = usedKeyframeFallback
            )
        } catch (t: Throwable) {
            FrameCaptureResult(
                success = false,
                errorMessage = t.message ?: "抽出に失敗しました"
            )
        } finally {
            runCatching { retriever.release() }
            runCatching { decodedBitmap?.recycle() }
        }
    }

    private fun decodeExactNativeFrame(
        retriever: MediaMetadataRetriever,
        timeUs: Long
    ): Pair<Bitmap, Boolean>? {
        val params = MediaMetadataRetriever.BitmapParams().apply {
            preferredConfig = Bitmap.Config.ARGB_8888
        }
        val exact = runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, params)
        }.getOrNull() ?: runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
        }.getOrNull()
        if (exact != null) return exact to false

        val syncFallback = runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, params)
        }.getOrNull() ?: runCatching {
            retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }.getOrNull()
        return syncFallback?.let { it to true }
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

    private fun saveLosslessPngToGallery(
        context: Context,
        decodedBitmap: Bitmap,
        request: FrameCaptureRequest,
        displayName: String
    ): Pair<Int, Int>? {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/A-II Player")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }

        val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return null

        return try {
            val dims = resolver.openOutputStream(itemUri)?.use { out ->
                cropAndCompressPng(decodedBitmap, request, out)
            }
            if (dims == null) {
                runCatching { resolver.delete(itemUri, null, null) }
                return null
            }

            val publish = ContentValues().apply {
                put(MediaStore.Images.Media.WIDTH, dims.first)
                put(MediaStore.Images.Media.HEIGHT, dims.second)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
            }
            resolver.update(itemUri, publish, null, null)
            dims
        } catch (_: Throwable) {
            runCatching { resolver.delete(itemUri, null, null) }
            null
        }
    }
}
