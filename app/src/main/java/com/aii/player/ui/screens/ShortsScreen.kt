package com.aii.player.ui.screens

import android.os.SystemClock
import android.view.TextureView
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.PhotoCamera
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
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import com.aii.player.data.model.VideoItem
import com.aii.player.playback.FrameCaptureRequest
import com.aii.player.playback.PlaybackAnchor
import com.aii.player.playback.ShortsPlayerPool
import com.aii.player.ui.components.MediaQualityBadgeRow
import com.aii.player.ui.theme.AccentBlue
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged

private const val MAX_SHORT_VIDEO_ZOOM = 10f

/**
 * Fullscreen pure-OLED vertical Short Video feed (bottom bar hidden; single Back returns to list):
 * - Zero-delay, zero-wait 3-slot pre-warmed ShortsPlayerPool: previous, current, and next Shorts
 *   each own a dedicated ExoPlayer + TextureView with their first frame pre-decoded offscreen
 * - Switches active playback immediately on pager targetPage (never waits for settledPage)
 * - ZERO thumbnail flash, ZERO play-icon flash on scroll, ZERO stale paused-frame bleed
 * - Full 1.0x - 10.0x pinch-to-zoom, pan while zoomed, and double-tap 1x<->2x toggle
 * - Left-side instant background lossless PNG frame capture (8-bit ARGB_8888 PNG, including active zoom/pan crop)
 */
@OptIn(UnstableApi::class)
@Composable
fun ShortsScreen(
    shortVideos: List<VideoItem>,
    activeShortUri: String?,
    shortJumpNonce: Int,
    isRandomMode: Boolean,
    favoriteKeys: Set<String>,
    shortsPool: ShortsPlayerPool,
    isInPipMode: Boolean,
    hasPermission: Boolean,
    showArtistName: Boolean,
    onRequestPermission: () -> Unit,
    onTargetPageChanged: (Int) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onToggleRandomMode: () -> Unit,
    onCaptureFrame: (FrameCaptureRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    if (!hasPermission) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(BgDark),
            contentAlignment = Alignment.Center
        ) {
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentBlue,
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
                .background(BgDark),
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

    var isActivePageZoomed by remember { mutableStateOf(false) }

    // Jump immediately (zero animation wait) when saved Short or random shuffle resets
    LaunchedEffect(shortJumpNonce, shortVideos.size) {
        if (shortVideos.isEmpty()) return@LaunchedEffect
        val targetIdx = activeShortUri
            ?.let { uri -> shortVideos.indexOfFirst { it.uriString == uri } }
            ?.takeIf { it >= 0 }
            ?: 0
        if (pagerState.currentPage != targetIdx) {
            isActivePageZoomed = false
            pagerState.scrollToPage(targetIdx)
        }
    }

    // Zero-delay switch: react immediately on targetPage commit (never wait for settledPage!)
    LaunchedEffect(pagerState, shortVideos) {
        snapshotFlow { pagerState.targetPage }
            .distinctUntilChanged()
            .collect { targetPage ->
                isActivePageZoomed = false
                if (targetPage in shortVideos.indices) {
                    onTargetPageChanged(targetPage)
                }
            }
    }

    LaunchedEffect(isInPipMode) {
        if (isInPipMode) {
            isActivePageZoomed = false
        }
    }

    val liveVideoAspectRatio by shortsPool.activeAspectRatio.collectAsStateWithLifecycle()
    val liveQualityBadges by shortsPool.activeQualityBadges.collectAsStateWithLifecycle()
    val poolActiveUri by shortsPool.activeUri.collectAsStateWithLifecycle()
    val isUserPaused by shortsPool.isUserPaused.collectAsStateWithLifecycle()
    val renderedUris by shortsPool.renderedUris.collectAsStateWithLifecycle()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(BgDark)
    ) {
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            userScrollEnabled = !isActivePageZoomed && !isInPipMode,
            key = { index -> shortVideos[index].uriString },
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val video = shortVideos[page]
            val isTargetPage = pagerState.targetPage == page
            val isActivePoolVideo = poolActiveUri == video.uriString
            val isFrameReady = video.uriString in renderedUris
            val isFavorite = video.uriString in favoriteKeys
            val haptic = LocalHapticFeedback.current

            var zoomScale by remember(video.uriString) { mutableFloatStateOf(1f) }
            var panOffsetX by remember(video.uriString) { mutableFloatStateOf(0f) }
            var panOffsetY by remember(video.uriString) { mutableFloatStateOf(0f) }
            var isPinching by remember(video.uriString) { mutableStateOf(false) }
            var pageSize by remember { mutableStateOf(IntSize.Zero) }
            var videoBoxSize by remember(video.uriString) { mutableStateOf(IntSize.Zero) }
            var capturePulse by remember(video.uriString) { mutableStateOf(false) }

            LaunchedEffect(capturePulse) {
                if (capturePulse) {
                    delay(180L)
                    capturePulse = false
                }
            }

            // Reset zoom when leaving page or entering PiP
            LaunchedEffect(isTargetPage, isInPipMode) {
                if (!isTargetPage || isInPipMode) {
                    zoomScale = 1f
                    panOffsetX = 0f
                    panOffsetY = 0f
                    isPinching = false
                }
            }

            // Disable VerticalPager scroll while zoomed so vertical panning is 100% fluid
            LaunchedEffect(isTargetPage, zoomScale, isPinching) {
                if (isTargetPage) {
                    isActivePageZoomed = zoomScale > 1.02f || isPinching
                }
            }

            val smoothZoom by animateFloatAsState(
                targetValue = zoomScale,
                animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
                label = "shortVideoZoom"
            )
            val effectiveZoom = if (isPinching) zoomScale else smoothZoom

            val latestInPip by rememberUpdatedState(isInPipMode)
            val latestTogglePlay by rememberUpdatedState(onTogglePlayPause)

            val fallbackRatio = if (video.width > 0 && video.height > 0) {
                (video.width.toFloat() / video.height.toFloat()).coerceIn(0.35f, 1.0f)
            } else {
                9f / 16f
            }
            val effectiveRatio = if (isActivePoolVideo) {
                liveVideoAspectRatio.coerceIn(0.35f, 1.0f)
            } else {
                fallbackRatio
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(BgDark)
                    .clipToBounds()
                    .onSizeChanged { pageSize = it }
                    .pointerInput(video.uriString) {
                        detectTapGestures(
                            onTap = {
                                if (!latestInPip) {
                                    latestTogglePlay()
                                }
                            },
                            onDoubleTap = {
                                if (!latestInPip) {
                                    if (zoomScale > 1.05f) {
                                        zoomScale = 1f
                                        panOffsetX = 0f
                                        panOffsetY = 0f
                                    } else {
                                        zoomScale = 2.0f
                                    }
                                }
                            }
                        )
                    }
                    // Pinch-to-zoom (up to 10x) & zoomed pan without interfering with 1x VerticalPager swipe
                    .pointerInput(video.uriString) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            if (latestInPip) return@awaitEachGesture

                            var hadMultiTouch = false
                            var panActive = false
                            var totalDx = 0f
                            var totalDy = 0f

                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val pressed = event.changes.filter { it.pressed }
                                    if (pressed.isEmpty()) break

                                    if (pressed.size >= 2) {
                                        hadMultiTouch = true
                                        isPinching = true
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val newZoom = (zoomScale * zoomChange).coerceIn(1f, MAX_SHORT_VIDEO_ZOOM)
                                        zoomScale = newZoom
                                        if (newZoom <= 1.01f) {
                                            panOffsetX = 0f
                                            panOffsetY = 0f
                                        } else {
                                            val maxPanX = (pageSize.width * (newZoom - 1f)) * 0.5f
                                            val maxPanY = (pageSize.height * (newZoom - 1f)) * 0.5f
                                            panOffsetX = (panOffsetX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                            panOffsetY = (panOffsetY + panChange.y).coerceIn(-maxPanY, maxPanY)
                                        }
                                        pressed.forEach { if (it.positionChanged()) it.consume() }
                                    } else if (pressed.size == 1 && !hadMultiTouch && zoomScale > 1.02f) {
                                        val change = pressed[0]
                                        val delta = change.positionChange()
                                        if (delta == Offset.Zero) continue
                                        totalDx += delta.x
                                        totalDy += delta.y
                                        if (!panActive && hypot(totalDx, totalDy) > touchSlop) {
                                            panActive = true
                                        }
                                        if (panActive) {
                                            val maxPanX = (pageSize.width * (zoomScale - 1f)) * 0.5f
                                            val maxPanY = (pageSize.height * (zoomScale - 1f)) * 0.5f
                                            panOffsetX = (panOffsetX + delta.x).coerceIn(-maxPanX, maxPanX)
                                            panOffsetY = (panOffsetY + delta.y).coerceIn(-maxPanY, maxPanY)
                                            change.consume()
                                        }
                                    } else if (pressed.size == 1 && hadMultiTouch) {
                                        // Consume lingering single-finger release after 2-finger pinch
                                        pressed[0].consume()
                                    }
                                }
                            } finally {
                                isPinching = false
                            }
                        }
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

                // Dedicated per-page pre-warmed video surface (NO MediaThumbnail underneath!)
                // Hidden until its OWN first decoded frame is rendered so stale frames never leak
                ShortPageVideoSurface(
                    uri = video.uriString,
                    pool = shortsPool,
                    modifier = videoSizingModifier
                        .onSizeChanged { videoBoxSize = it }
                        .graphicsLayer {
                            val z = if (isInPipMode) 1f else effectiveZoom
                            scaleX = z
                            scaleY = z
                            translationX = if (isInPipMode) 0f else panOffsetX
                            translationY = if (isInPipMode) 0f else panOffsetY
                            alpha = if (isFrameReady) 1f else 0f
                        }
                )

                // Show Play icon STRICTLY when the user explicitly tapped to pause this active Short
                if (isTargetPage && isActivePoolVideo && !isInPipMode && isUserPaused) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.54f))
                            .border(0.75.dp, Color.White.copy(alpha = 0.25f), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "再生",
                            tint = Color.White,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                }

                if (!isInPipMode) {
                    // Subtle bottom scrim for legibility over fullscreen edge-to-edge video
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(152.dp)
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
                            .navigationBarsPadding()
                            .padding(end = 12.dp, bottom = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        val heartTint by animateColorAsState(
                            targetValue = if (isFavorite) VideoRed else Color.White,
                            animationSpec = tween(140),
                            label = "shortHeartTint"
                        )
                        val heartBg by animateColorAsState(
                            targetValue = if (isFavorite) VideoRed.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.48f),
                            animationSpec = tween(140),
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
                            targetValue = if (isRandomMode) AccentBlue else Color.White,
                            animationSpec = tween(140),
                            label = "shortRandomTint"
                        )
                        val randomBg by animateColorAsState(
                            targetValue = if (isRandomMode) AccentBlue.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.48f),
                            animationSpec = tween(140),
                            label = "shortRandomBg"
                        )
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(randomBg)
                                .border(
                                    0.75.dp,
                                    if (isRandomMode) AccentBlue else Color.White.copy(alpha = 0.22f),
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

                    // Bottom-left column: PNG capture icon + compact HI RES / HI AUDIO badges + title
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .navigationBarsPadding()
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 70.dp, bottom = 18.dp)
                    ) {
                        if (isTargetPage) {
                            val captureBg by animateColorAsState(
                                targetValue = if (capturePulse) AccentBlue.copy(alpha = 0.34f) else Color.Black.copy(alpha = 0.48f),
                                animationSpec = tween(120),
                                label = "shortCaptureBg"
                            )
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .clip(CircleShape)
                                    .background(captureBg)
                                    .border(
                                        0.75.dp,
                                        if (capturePulse) AccentBlue else Color.White.copy(alpha = 0.22f),
                                        CircleShape
                                    )
                                    .clickable {
                                        val livePosMs = shortsPool.currentPositionMs()
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        capturePulse = true
                                        onCaptureFrame(
                                            FrameCaptureRequest(
                                                videoUri = video.uriString,
                                                title = video.title,
                                                positionMs = livePosMs,
                                                zoomScale = effectiveZoom,
                                                panOffsetX = panOffsetX,
                                                panOffsetY = panOffsetY,
                                                stageWidthPx = pageSize.width.toFloat(),
                                                stageHeightPx = pageSize.height.toFloat(),
                                                videoBoxWidthPx = videoBoxSize.width.toFloat(),
                                                videoBoxHeightPx = videoBoxSize.height.toFloat()
                                            )
                                        )
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PhotoCamera,
                                    contentDescription = "フレーム抽出",
                                    tint = if (capturePulse) AccentBlue else Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        if (isTargetPage && isActivePoolVideo && liveQualityBadges.hasAny) {
                            MediaQualityBadgeRow(
                                badges = liveQualityBadges,
                                modifier = Modifier.padding(start = 2.dp, bottom = 4.dp)
                            )
                        }

                        Text(
                            text = video.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 2.dp)
                        )
                        if (showArtistName && video.artist.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = video.artist,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White.copy(alpha = 0.72f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 2.dp)
                            )
                        }
                    }

                    // Ultra-slim 2.5dp live progress & seek bar along the bottom edge
                    if (isTargetPage && isActivePoolVideo) {
                        ShortBottomProgressBar(
                            playbackAnchorFlow = shortsPool.playbackAnchor,
                            onSeekTo = onSeekTo,
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .navigationBarsPadding()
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

@OptIn(UnstableApi::class)
@Composable
private fun ShortPageVideoSurface(
    uri: String,
    pool: ShortsPlayerPool,
    modifier: Modifier = Modifier
) {
    var textureViewRef by remember(uri) { mutableStateOf<TextureView?>(null) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            TextureView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                isOpaque = true
                textureViewRef = this
                pool.registerTextureView(uri, this)
            }
        },
        update = { view ->
            pool.registerTextureView(uri, view)
        }
    )

    DisposableEffect(pool, uri) {
        onDispose {
            textureViewRef?.let { tv ->
                pool.unregisterTextureView(uri, tv)
            }
            textureViewRef = null
        }
    }
}
