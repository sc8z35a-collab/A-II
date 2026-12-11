package com.aii.player.ui.components

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.SurfaceVariantDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object ThumbnailCache {
    private val cache = LruCache<String, Bitmap>(80)

    fun get(key: String): Bitmap? = cache.get(key)
    fun put(key: String, bitmap: Bitmap) {
        cache.put(key, bitmap)
    }
}

@Composable
fun MediaThumbnail(
    uriString: String?,
    albumId: Long? = null,
    isVideo: Boolean = false,
    size: Dp = 52.dp,
    cornerRadius: Dp = 10.dp,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val cacheKey = remember(uriString, albumId, isVideo) {
        "${if (isVideo) "v" else "a"}:${uriString.orEmpty()}:${albumId ?: -1L}"
    }
    var bitmap by remember(cacheKey) { mutableStateOf(ThumbnailCache.get(cacheKey)) }

    LaunchedEffect(cacheKey) {
        if (bitmap != null || uriString.isNullOrBlank()) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) {
            loadThumbnailSafe(context, uriString, albumId, isVideo)
        }
        if (loaded != null) {
            ThumbnailCache.put(cacheKey, loaded)
            bitmap = loaded
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.linearGradient(
                    colors = if (isVideo) {
                        listOf(SurfaceVariantDark, AccentRose.copy(alpha = 0.25f))
                    } else {
                        listOf(SurfaceVariantDark, AccentCyan.copy(alpha = 0.22f))
                    }
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = if (isVideo) Icons.Rounded.PlayCircle else Icons.Rounded.MusicNote,
                contentDescription = null,
                tint = if (isVideo) AccentRose else AccentCyan,
                modifier = Modifier.size(size * 0.45f)
            )
        }
    }
}

private fun loadThumbnailSafe(
    context: Context,
    uriString: String,
    albumId: Long?,
    isVideo: Boolean
): Bitmap? {
    val resolver = context.contentResolver
    val targetSize = Size(320, 320)

    // 1. Try direct content URI thumbnail (works for both Audio & Video on Android 10+)
    runCatching {
        resolver.loadThumbnail(Uri.parse(uriString), targetSize, null)
    }.getOrNull()?.let { return it }

    // 2. Fallback to MediaStore AlbumArt URI for audio files
    if (!isVideo && albumId != null && albumId > 0L) {
        runCatching {
            val albumArtUri = ContentUris.withAppendedId(
                Uri.parse("content://media/external/audio/albumart"),
                albumId
            )
            resolver.loadThumbnail(albumArtUri, targetSize, null)
        }.getOrNull()?.let { return it }
    }

    return null
}

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val seconds = totalSec % 60L
    return if (hours > 0L) {
        String.format("%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%d:%02d", minutes, seconds)
    }
}
