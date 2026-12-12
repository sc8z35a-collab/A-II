package com.aii.player.ui.screens

import android.os.SystemClock
import android.view.TextureView
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.aii.player.data.model.VideoItem
import com.aii.player.playback.PlaybackAnchor
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Fullscreen pure-OLED vertical Short Video feed:
 * - Automatically displays ONLY videos whose display aspect ratio matches vertical Shorts (~9:16)
 * - Plays full native resolution lossless video edge-to-edge on pure #000000
 * - Silky 120FPS VerticalPager: swipe up = next Short, swipe down = previous Short
 * - Right-side Heart button saves straight to Favorites; Random button triggers 2+ day unwatched weighted random feed
 * - Automatically saves & resumes the exact watched Short video and playback timestamp across tabs and restarts
 */
@OptIn(UnstableApi::class)
@Composable
fun ShortsScreen(
    shortVideos: List<VideoItem>,
    activeShortUri: String?,
    shortJumpNonce: Int,
    isRandomMode: Boolean,
    favoriteKeys: Set<String>,
    player: Player?,
    isPlaying: Boolean,
    isInPipMode: Boolean,
    hasPermission: Boolean,
    showArtistName: Boolean,
    playbackAnchorFlow: StateFlow<PlaybackAnchor>,
    videoAspectRatioFlow: StateFlow<Float>,
    videoSurfaceRebindNonceFlow: StateFlow<Int>,
    bottomChromePadding: Dp,
    onRequestPermission: () -> Unit,
    onActivePageChanged: (VideoItem) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onToggleRandomMode: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!hasPermission) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(BgDark)
                .padding(bottom = bottomChromePadding),
            contentAlignment = Alignment.Center
        ) {
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentCyan,
                    contentColor = Color.White
                )
            ) {
                Text("許可", color = Color.White)
            }
        }
        return
    }

    if (shortVideos.isEmpty()) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(BgDark)
                .padding(bottom = bottomChromePadding),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "0件",
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
        }
        return
    }

    val initialPage = remember(shortVideos, activeShortUri) {
        val idx = activeShortUri?.let { uri -> shortVideos.indexOfFirst { it.uriString == uri } } ?: 0
        idx.coerceIn(0, shortVideos.lastIndex)
    }

    val pagerState = rememberPagerState(
        initialPage = initialPage,
        pageCount = { shortVideos.size }
    )

    // Jump cleanly to saved Short or top of newly shuffled feed when list / random mode resets
    LaunchedEffect(shortJumpNonce, shortVideos.size) {
        if (shortVideos.isEmpty()) return@LaunchedEffect
        val targetIdx = activeShortUri
            ?.let { uri -> shortVideos.indexOfFirst { it.uriString == uri } }
            ?.takeIf { it >= 0 }
            ?: 0
        if (pagerState.currentPage != targetIdx) {
            pagerState.scrollToPage(targetIdx)
        }
    }

    // Play & persist exact video whenever settled page changes
    LaunchedEffect(pagerState, shortVideos) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { page ->
                shortVideos.getOrNull(page)?.let { video ->
                    onActivePageChanged(video)
                }
            }
    }

    val liveVideoAspectRatio by videoAspectRatioFlow.collectAsStateWithLifecycle()
    val rebindNonce by videoSurfaceRebindNonceFlow.collectAsStateWithLifecycle()
    var showTapFeedback by remember { mutableStateOf(false) }

    LaunchedEffect(showTapFeedback) {
        if (showTapFeedback) {
            delay(550L)
            showTapFeedback = false
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BgDark)
            .padding(bottom = if (isInPipMode) 0.dp else bottomChromePadding)
    ) {
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            key = { index -> shortVideos[index].uriString },
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val video = shortVideos[page]
            val isSettledPage = pagerState.settledPage == page
            val isFavorite = video.uriString in favoriteKeys
            val fallbackRatio = if (video.width > 0 && video.height > 0) {
                (video.width.toFloat() / video.height.toFloat()).coerceIn(0.35f, 1.0f)
            } else {
                9f / 16f
            }
            val effectiveRatio = if (isSettledPage) {
                liveVideoAspectRatio.coerceIn(0.35f, 1.0f)
            } else {
                fallbackRatio
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(BgDark)
                    .clipToBounds()
                    .pointerInput(video.uriString) {
                        detectTapGestures(
                            onTap = {
                                if (!isInPipMode) {
                                    onTogglePlayPause()
                                    showTapFeedback = true
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                val stageRatio = maxWidth.value / maxHeight.value.coerceAtLeast(1f)
                val videoSizingModifier = if (effectiveRatio >= stageRatio) {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(effectiveRatio)
                } else {
                    Modifier
                        .fillMaxHeight()
                        .aspectRatio(effectiveRatio)
                }

                // Instant HD poster underneath prevents any black flash during vertical swipe
                MediaThumbnail(
                    uriString = video.uriString,
                    isVideo = true,
                    size = 420.dp,
                    cornerRadius = 0.dp,
                    highResolution = true,
                    modifier = videoSizingModifier
                )

                // Full native resolution lossless video surface mounted on the active settled Short
                if (isSettledPage && player != null) {
                    ShortTextureVideoHost(
                        player = player,
                        videoKey = video.uriString,
                        rebindNonce = rebindNonce,
                        modifier = videoSizingModifier
                    )
                }

                // Brief Play/Pause feedback badge on center tap
                AnimatedVisibility(
                    visible = isSettledPage && !isInPipMode && (showTapFeedback || !isPlaying),
                    enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.82f, animationSpec = tween(140)),
                    exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.86f, animationSpec = tween(160)),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Box(
                        modifier = Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.56f))
                            .border(0.75.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                if (!isInPipMode) {
                    // Subtle bottom scrim for legibility
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(140.dp)
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f))
                                )
                            )
                    )

                    // Right-side floating controls: Heart (Favorite) + Random (2+ day unheard weighted shuffle)
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 12.dp, bottom = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        val heartTint by animateColorAsState(
                            targetValue = if (isFavorite) VideoRed else Color.White,
                            animationSpec = tween(150),
                            label = "shortHeartTint"
                        )
                        val heartBg by animateColorAsState(
                            targetValue = if (isFavorite) VideoRed.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.48f),
                            animationSpec = tween(150),
                            label = "shortHeartBg"
                        )
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(heartBg)
                                .border(
                                    0.75.dp,
                                    if (isFavorite) VideoRed.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.22f),
                                    CircleShape
                                )
                                .clickable { onToggleFavorite(video.uriString) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = "お気に入り",
                                tint = heartTint,
                                modifier = Modifier.size(23.dp)
                            )
                        }

                        val randomTint by animateColorAsState(
                            targetValue = if (isRandomMode) AccentCyan else Color.White,
                            animationSpec = tween(150),
                            label = "shortRandomTint"
                        )
                        val randomBg by animateColorAsState(
                            targetValue = if (isRandomMode) AccentCyan.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.48f),
                            animationSpec = tween(150),
                            label = "shortRandomBg"
                        )
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(randomBg)
                                .border(
                                    0.75.dp,
                                    if (isRandomMode) AccentCyan else Color.White.copy(alpha = 0.22f),
                                    CircleShape
                                )
                                .clickable(onClick = onToggleRandomMode),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Shuffle,
                                contentDescription = "ランダム",
                                tint = randomTint,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    // Minimal bottom-left title (+ optional artist)
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(start = 14.dp, end = 70.dp, bottom = 18.dp)
                    ) {
                        Text(
                            text = video.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (showArtistName && video.artist.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = video.artist,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Ultra-slim 2.5dp live progress & seek bar along the bottom edge
                    if (isSettledPage) {
                        ShortBottomProgressBar(
                            playbackAnchorFlow = playbackAnchorFlow,
                            onSeekTo = onSeekTo,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ShortBottomProgressBar(
    playbackAnchorFlow: StateFlow<PlaybackAnchor>,
    onSeekTo: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val anchor by playbackAnchorFlow.collectAsStateWithLifecycle()
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var liveFraction by remember { mutableFloatStateOf(0f) }
    var widthPx by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(anchor, isDragging) {
        val dur = anchor.durationMs
        if (dur <= 0L) {
            liveFraction = 0f
            return@LaunchedEffect
        }
        if (isDragging) return@LaunchedEffect
        if (!anchor.isPlaying) {
            liveFraction = (anchor.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            return@LaunchedEffect
        }
        while (true) {
            withFrameMillis {
                val elapsed = (SystemClock.elapsedRealtime() - anchor.anchorElapsedMs).coerceAtLeast(0L)
                val pos = (anchor.positionMs + elapsed).coerceIn(0L, dur)
                liveFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
        }
    }

    val fraction = if (isDragging) dragFraction else liveFraction

    Box(
        modifier = modifier
            .height(14.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(anchor.durationMs) {
                detectTapGestures { offset ->
                    if (anchor.durationMs > 0L) {
                        val f = (offset.x / widthPx).coerceIn(0f, 1f)
                        liveFraction = f
                        onSeekTo((f * anchor.durationMs).roundToLong())
                    }
                }
            }
            .pointerInput(anchor.durationMs) {
                detectHorizontalDragGestures(
                    onDragStart = { start ->
                        if (anchor.durationMs > 0L) {
                            isDragging = true
                            dragFraction = (start.x / widthPx).coerceIn(0f, 1f)
                        }
                    },
                    onDragEnd = {
                        if (isDragging) {
                            isDragging = false
                            liveFraction = dragFraction
                            onSeekTo((dragFraction * anchor.durationMs).roundToLong())
                        }
                    },
                    onDragCancel = { isDragging = false },
                    onHorizontalDrag = { change, _ ->
                        if (anchor.durationMs > 0L) {
                            change.consume()
                            dragFraction = (change.position.x / widthPx).coerceIn(0f, 1f)
                        }
                    }
                )
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isDragging) 4.dp else 2.5.dp)
        ) {
            val y = size.height / 2f
            val h = size.height
            drawLine(
                color = SurfaceHairline.copy(alpha = 0.7f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = h,
                cap = StrokeCap.Butt
            )
            val fillX = size.width * fraction.coerceIn(0f, 1f)
            if (fillX > 0.5f) {
                drawLine(
                    color = VideoRed,
                    start = Offset(0f, y),
                    end = Offset(fillX, y),
                    strokeWidth = h,
                    cap = StrokeCap.Butt
                )
            }
        }
    }
}

@Composable
private fun ShortTextureVideoHost(
    player: Player,
    videoKey: String,
    rebindNonce: Int,
    modifier: Modifier = Modifier
) {
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                isOpaque = true
                player.setVideoTextureView(this)
                textureViewRef = this
            }
        },
        update = { view ->
            player.setVideoTextureView(view)
        }
    )

    LaunchedEffect(player, videoKey, rebindNonce) {
        val tv = textureViewRef ?: return@LaunchedEffect
        player.clearVideoTextureView(tv)
        player.setVideoTextureView(tv)
    }

    DisposableEffect(player, videoKey) {
        onDispose {
            textureViewRef?.let { tv ->
                player.clearVideoTextureView(tv)
            }
        }
    }
}
