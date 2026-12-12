package com.aii.player.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.view.SurfaceView
import android.view.TextureView
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.MediaQualityBadges
import com.aii.player.data.model.PlaybackMode
import com.aii.player.playback.FrameCaptureRequest
import com.aii.player.playback.PlaybackAnchor
import com.aii.player.ui.components.MediaQualityBadgeRow
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.components.formatDurationMs
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private enum class DragAxis {
    NONE,
    HORIZONTAL,
    VERTICAL
}

private const val MAX_VIDEO_ZOOM = 10f

/**
 * Unified Portrait, Fullscreen Landscape & Picture-in-Picture Player on pure OLED #000000:
 * - Portrait & landscape video fills 100% edge-to-edge preserving full native resolution aspect ratio
 * - Video pinch-to-zoom up to 10.0x with pan & double-tap toggle (no zoom badge displayed)
 * - 120FPS 3-slot continuous horizontal swipe carousel (left = next song/video, right = previous)
 * - Short-distance upward/downward vertical swipe collapse while playback continues
 * - Auto-hides ALL UI overlays + system bars after 3.5s during playback, and reappears immediately
 *   when screen turns back on / app resumes (foregroundNonceFlow)
 * - Hides all overlay chrome automatically while inside Android Picture-in-Picture mode
 * - Ultra-slim 2.5dp Canvas progress bar with zero-IPC 120FPS interpolation
 * - Bottom transport buttons strictly limited to Play/Pause and Continuous Play (Repeat)
 */
@OptIn(UnstableApi::class)
@Composable
fun NowPlayingScreen(
    track: LibraryTrack,
    previousTrack: LibraryTrack?,
    nextTrack: LibraryTrack?,
    mode: PlaybackMode,
    player: Player?,
    isPlaying: Boolean,
    isFullyExpanded: Boolean,
    isInPipMode: Boolean,
    isFavorite: Boolean,
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    autoHideControls: Boolean,
    playbackAnchorFlow: StateFlow<PlaybackAnchor>,
    videoAspectRatioFlow: StateFlow<Float>,
    qualityBadgesFlow: StateFlow<MediaQualityBadges>,
    videoSurfaceRebindNonceFlow: StateFlow<Int>,
    foregroundNonceFlow: StateFlow<Int>,
    repeatMode: Int,
    onCollapse: () -> Unit,
    onSheetDragStart: () -> Unit,
    onSheetDragDelta: (Float) -> Unit,
    onSheetDragEnd: (velocityY: Float) -> Unit,
    onSwitchMode: (PlaybackMode) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenPairDialog: () -> Unit,
    onCaptureFrame: (FrameCaptureRequest) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val videoAspectRatio by videoAspectRatioFlow.collectAsStateWithLifecycle()
    val qualityBadges by qualityBadgesFlow.collectAsStateWithLifecycle()
    val videoSurfaceRebindNonce by videoSurfaceRebindNonceFlow.collectAsStateWithLifecycle()
    val foregroundNonce by foregroundNonceFlow.collectAsStateWithLifecycle()
    val showVideo = mode == PlaybackMode.VIDEO && track.hasVideo && player != null

    var controlsVisible by remember { mutableStateOf(true) }
    var interactionNonce by remember { mutableIntStateOf(0) }
    var isScrubbing by remember { mutableStateOf(false) }
    var capturePulse by remember { mutableStateOf(false) }

    // Video pinch-to-zoom (up to 10x) and pan state
    var zoomScale by remember(track.trackId, showVideo) { mutableFloatStateOf(1f) }
    var panOffsetX by remember(track.trackId, showVideo) { mutableFloatStateOf(0f) }
    var panOffsetY by remember(track.trackId, showVideo) { mutableFloatStateOf(0f) }
    var isPinching by remember { mutableStateOf(false) }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }
    var videoBoxSize by remember(track.trackId, showVideo) { mutableStateOf(IntSize.Zero) }

    // Smooth horizontal 3-slot carousel drag offset (updated synchronously at 120FPS)
    var horizontalDragX by remember { mutableFloatStateOf(0f) }
    var horizontalAnimJob by remember { mutableStateOf<Job?>(null) }

    val smoothZoom by animateFloatAsState(
        targetValue = zoomScale,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
        label = "videoZoom"
    )
    val effectiveZoom = if (isPinching) zoomScale else smoothZoom

    LaunchedEffect(capturePulse) {
        if (capturePulse) {
            delay(180L)
            capturePulse = false
        }
    }

    fun registerInteraction() {
        interactionNonce++
        if (!controlsVisible) controlsVisible = true
    }

    // Re-reveal UI whenever user wakes screen off -> on or returns to app
    LaunchedEffect(foregroundNonce) {
        if (foregroundNonce > 0 && !isInPipMode) {
            controlsVisible = true
            interactionNonce++
        }
    }

    // Reset zoom & reveal controls cleanly on exiting PiP
    LaunchedEffect(isInPipMode) {
        if (isInPipMode) {
            zoomScale = 1f
            panOffsetX = 0f
            panOffsetY = 0f
        } else {
            controlsVisible = true
            interactionNonce++
        }
    }

    // Auto-hide UI & system bars after 3.5s during playback ONLY when autoHideControls setting is ON
    LaunchedEffect(autoHideControls, controlsVisible, isPlaying, isFullyExpanded, isInPipMode, interactionNonce, isScrubbing) {
        if (autoHideControls && isFullyExpanded && !isInPipMode && controlsVisible && isPlaying && !isScrubbing) {
            delay(3_500L)
            controlsVisible = false
        }
    }

    // Keep controls revealed immediately if user turns auto-hide OFF in Settings
    LaunchedEffect(autoHideControls) {
        if (!autoHideControls && !isInPipMode) {
            controlsVisible = true
        }
    }

    // Ensure controls reappear cleanly whenever sheet collapses or resumes expanding
    LaunchedEffect(isFullyExpanded) {
        if (!isFullyExpanded) {
            controlsVisible = true
        }
    }

    val effectiveControlsVisible = controlsVisible && !isInPipMode

    // Immersive system bars synchronized with controlsVisible only when fully expanded & outside PiP
    val activity = remember(context) { context.findActivity() }
    LaunchedEffect(effectiveControlsVisible, isFullyExpanded, isInPipMode, activity) {
        if (isInPipMode) return@LaunchedEffect
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (isFullyExpanded && !effectiveControlsVisible) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(activity) {
        onDispose {
            val window = activity?.window ?: return@onDispose
            WindowCompat.getInsetsController(window, window.decorView)
                .show(WindowInsetsCompat.Type.systemBars())
        }
    }

    val latestNext by rememberUpdatedState(onSkipNext)
    val latestPrev by rememberUpdatedState(onSkipPrevious)
    val latestPrevTrack by rememberUpdatedState(previousTrack)
    val latestNextTrack by rememberUpdatedState(nextTrack)
    val latestShowVideo by rememberUpdatedState(showVideo)
    val latestInPip by rememberUpdatedState(isInPipMode)
    val latestVStart by rememberUpdatedState(onSheetDragStart)
    val latestVDelta by rememberUpdatedState(onSheetDragDelta)
    val latestVEnd by rememberUpdatedState(onSheetDragEnd)

    val artworkScale by animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.92f,
        animationSpec = spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMediumLow),
        label = "artworkScale"
    )

    val playBtnCorner by animateDpAsState(
        targetValue = if (isPlaying) 20.dp else 30.dp,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMedium),
        label = "playBtnCorner"
    )

    val isVideoTitle = mode == PlaybackMode.VIDEO || track.audioItem == null
    val titleColor by animateColorAsState(
        targetValue = if (isVideoTitle) VideoRed else SongBlue,
        animationSpec = tween(durationMillis = 180),
        label = "playerTitleColor"
    )
    val accentColor by animateColorAsState(
        targetValue = if (mode == PlaybackMode.VIDEO) VideoRed else AccentCyan,
        animationSpec = tween(durationMillis = 200),
        label = "playerAccent"
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(BgDark)
            .onSizeChanged { stageSize = it }
            // Single tap toggles UI visibility, double-tap toggles video zoom
            .pointerInput(track.trackId, showVideo) {
                detectTapGestures(
                    onTap = {
                        if (!latestInPip) {
                            controlsVisible = !controlsVisible
                            interactionNonce++
                        }
                    },
                    onDoubleTap = {
                        if (latestShowVideo && !latestInPip) {
                            interactionNonce++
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
            // Unified multi-touch pinch-zoom (up to 10x) + zoomed pan + silky 1:1 2-axis swipe gestures
            .pointerInput(track.trackId, showVideo) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    if (latestInPip) return@awaitEachGesture
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(firstDown.uptimeMillis, firstDown.position)

                    var axis = DragAxis.NONE
                    var hadMultiTouch = false
                    var moved = false
                    var totalDx = 0f
                    var totalDy = 0f

                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break

                        if (pressed.size >= 2 && latestShowVideo) {
                            hadMultiTouch = true
                            isPinching = true
                            if (axis == DragAxis.VERTICAL) {
                                latestVEnd(0f)
                            }
                            axis = DragAxis.NONE
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val newZoom = (zoomScale * zoomChange).coerceIn(1f, MAX_VIDEO_ZOOM)
                            zoomScale = newZoom
                            if (newZoom <= 1.01f) {
                                panOffsetX = 0f
                                panOffsetY = 0f
                            } else {
                                val maxPanX = (stageSize.width * (newZoom - 1f)) * 0.5f
                                val maxPanY = (stageSize.height * (newZoom - 1f)) * 0.5f
                                panOffsetX = (panOffsetX + panChange.x).coerceIn(-maxPanX, maxPanX)
                                panOffsetY = (panOffsetY + panChange.y).coerceIn(-maxPanY, maxPanY)
                            }
                            pressed.forEach { if (it.positionChanged()) it.consume() }
                            moved = true
                        } else if (pressed.size == 1 && !hadMultiTouch) {
                            val change = pressed[0]
                            val delta = change.positionChange()
                            if (delta == Offset.Zero) continue

                            velocityTracker.addPosition(change.uptimeMillis, change.position)

                            if (latestShowVideo && zoomScale > 1.02f) {
                                val maxPanX = (stageSize.width * (zoomScale - 1f)) * 0.5f
                                val maxPanY = (stageSize.height * (zoomScale - 1f)) * 0.5f
                                panOffsetX = (panOffsetX + delta.x).coerceIn(-maxPanX, maxPanX)
                                panOffsetY = (panOffsetY + delta.y).coerceIn(-maxPanY, maxPanY)
                                change.consume()
                                moved = true
                            } else {
                                totalDx += delta.x
                                totalDy += delta.y

                                if (axis == DragAxis.NONE && hypot(totalDx, totalDy) > touchSlop * 0.75f) {
                                    val preferVerticalUp = totalDy < 0f && abs(totalDy) >= abs(totalDx) * 0.68f
                                    axis = if (!preferVerticalUp && abs(totalDx) >= abs(totalDy)) {
                                        horizontalAnimJob?.cancel()
                                        DragAxis.HORIZONTAL
                                    } else {
                                        latestVStart()
                                        DragAxis.VERTICAL
                                    }
                                }

                                when (axis) {
                                    DragAxis.HORIZONTAL -> {
                                        change.consume()
                                        moved = true
                                        val w = stageSize.width.toFloat().coerceAtLeast(1f)
                                        val rawNext = horizontalDragX + delta.x
                                        horizontalDragX = when {
                                            rawNext > 0f && latestPrevTrack == null ->
                                                (horizontalDragX + delta.x * 0.22f).coerceIn(0f, w * 0.22f)
                                            rawNext < 0f && latestNextTrack == null ->
                                                (horizontalDragX + delta.x * 0.22f).coerceIn(-w * 0.22f, 0f)
                                            else -> rawNext.coerceIn(-w, w)
                                        }
                                    }
                                    DragAxis.VERTICAL -> {
                                        change.consume()
                                        moved = true
                                        latestVDelta(delta.y)
                                    }
                                    DragAxis.NONE -> Unit
                                }
                            }
                        }
                    }

                    isPinching = false

                    if (moved) {
                        interactionNonce++
                        val velocity = velocityTracker.calculateVelocity()
                        when (axis) {
                            DragAxis.HORIZONTAL -> {
                                val w = stageSize.width.toFloat().coerceAtLeast(1f)
                                val vx = velocity.x
                                val curX = horizontalDragX
                                val commitNext = latestNextTrack != null &&
                                    (vx < -480f || (vx <= 220f && curX < -w * 0.22f))
                                val commitPrev = latestPrevTrack != null &&
                                    (vx > 480f || (vx >= -220f && curX > w * 0.22f))

                                horizontalAnimJob?.cancel()
                                horizontalAnimJob = scope.launch {
                                    when {
                                        commitNext -> {
                                            animate(
                                                initialValue = curX,
                                                targetValue = -w,
                                                initialVelocity = vx,
                                                animationSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = 400f
                                                )
                                            ) { v, _ -> horizontalDragX = v }
                                            latestNext()
                                            horizontalDragX = 0f
                                        }
                                        commitPrev -> {
                                            animate(
                                                initialValue = curX,
                                                targetValue = w,
                                                initialVelocity = vx,
                                                animationSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = 400f
                                                )
                                            ) { v, _ -> horizontalDragX = v }
                                            latestPrev()
                                            horizontalDragX = 0f
                                        }
                                        else -> {
                                            animate(
                                                initialValue = curX,
                                                targetValue = 0f,
                                                initialVelocity = vx,
                                                animationSpec = spring(
                                                    dampingRatio = 0.86f,
                                                    stiffness = 420f
                                                )
                                            ) { v, _ -> horizontalDragX = v }
                                        }
                                    }
                                }
                            }
                            DragAxis.VERTICAL -> {
                                latestVEnd(velocity.y)
                            }
                            DragAxis.NONE -> Unit
                        }
                    }
                }
            }
    ) {
        val isLandscape = maxWidth > maxHeight
        val screenRatio = (maxWidth.value / maxHeight.value.coerceAtLeast(1f))
        val artSize = if (isLandscape) {
            (maxHeight * 0.54f).coerceIn(130.dp, 230.dp)
        } else {
            (maxWidth * 0.74f).coerceIn(220.dp, 310.dp)
        }
        val stageW = stageSize.width.toFloat().coerceAtLeast(1f)

        val showPrevPreview by remember { derivedStateOf { horizontalDragX > 1f } }
        val showNextPreview by remember { derivedStateOf { horizontalDragX < -1f } }

        // 1. Fullscreen / Edge-to-Edge 3-Slot Carousel Media Stage
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds(),
            contentAlignment = Alignment.Center
        ) {
            if (showPrevPreview && previousTrack != null && !isInPipMode) {
                AdjacentTrackPreviewStage(
                    track = previousTrack,
                    preferVideoThumb = showVideo || previousTrack.audioItem == null,
                    showVideoThumbnails = showVideoThumbnails,
                    artSize = artSize,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = horizontalDragX - stageW
                        }
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = if (isInPipMode) 0f else horizontalDragX
                    },
                contentAlignment = Alignment.Center
            ) {
                val activePlayer = player
                if (mode == PlaybackMode.VIDEO && track.hasVideo && activePlayer != null) {
                    val ratio = videoAspectRatio.coerceIn(0.35f, 3.0f)
                    val videoSizingModifier = if (ratio >= screenRatio) {
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(ratio)
                    } else {
                        Modifier
                            .fillMaxHeight()
                            .aspectRatio(ratio)
                    }

                    val useDirectHardwareOverlay = (isFullyExpanded || isInPipMode) &&
                        horizontalDragX == 0f &&
                        effectiveZoom <= 1.005f &&
                        !isPinching

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds(),
                        contentAlignment = Alignment.Center
                    ) {
                        if (useDirectHardwareOverlay) {
                            DirectSurfaceVideoHost(
                                player = activePlayer,
                                rebindNonce = videoSurfaceRebindNonce,
                                modifier = videoSizingModifier
                                    .onSizeChanged { videoBoxSize = it }
                            )
                        } else {
                            TextureVideoHost(
                                player = activePlayer,
                                rebindNonce = videoSurfaceRebindNonce,
                                modifier = videoSizingModifier
                                    .onSizeChanged { videoBoxSize = it }
                                    .graphicsLayer {
                                        val z = if (isInPipMode) 1f else effectiveZoom
                                        scaleX = z
                                        scaleY = z
                                        translationX = if (isInPipMode) 0f else panOffsetX
                                        translationY = if (isInPipMode) 0f else panOffsetY
                                    }
                            )
                        }
                    }
                } else {
                    val isVideoOnly = track.audioItem == null
                    val thumbUri = if (isVideoOnly && !showVideoThumbnails) null else track.uriForMode(PlaybackMode.AUDIO)
                    val fallbackUri = if (!isVideoOnly && showVideoThumbnails) track.videoItem?.uriString else null
                    MediaThumbnail(
                        uriString = thumbUri,
                        albumId = track.audioItem?.albumId,
                        isVideo = isVideoOnly,
                        size = artSize,
                        cornerRadius = 22.dp,
                        highResolution = true,
                        fallbackUriString = fallbackUri,
                        modifier = Modifier.graphicsLayer {
                            scaleX = artworkScale
                            scaleY = artworkScale
                        }
                    )
                }
            }

            if (showNextPreview && nextTrack != null && !isInPipMode) {
                AdjacentTrackPreviewStage(
                    track = nextTrack,
                    preferVideoThumb = showVideo || nextTrack.audioItem == null,
                    showVideoThumbnails = showVideoThumbnails,
                    artSize = artSize,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = horizontalDragX + stageW
                        }
                )
            }
        }

        // 2. Top Overlay Controls
        AnimatedVisibility(
            visible = effectiveControlsVisible,
            enter = fadeIn(tween(200)) + slideInVertically(
                initialOffsetY = { -it / 6 },
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f)
            ),
            exit = fadeOut(tween(280)) + slideOutVertically(
                targetOffsetY = { -it / 6 },
                animationSpec = tween(240)
            ),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = if (isLandscape) 6.dp else 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = {
                        registerInteraction()
                        onCollapse()
                    }) {
                        Icon(
                            Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "閉じる",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }

                    if (track.hasVideo) {
                        SlidingModeToggle(
                            currentMode = mode,
                            isPaired = track.isPaired,
                            onSelectMode = { target ->
                                registerInteraction()
                                onSwitchMode(target)
                            }
                        )
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = {
                            registerInteraction()
                            onToggleFavorite()
                        }) {
                            Icon(
                                imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = "お気に入り",
                                tint = if (isFavorite) VideoRed else TextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        IconButton(onClick = {
                            registerInteraction()
                            onOpenPairDialog()
                        }) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = null,
                                tint = if (track.isPaired) AccentCyan else TextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }

        // 3. Bottom Overlay Controls (ONLY Play/Pause & Continuous Play buttons)
        AnimatedVisibility(
            visible = effectiveControlsVisible,
            enter = fadeIn(tween(200)) + slideInVertically(
                initialOffsetY = { it / 6 },
                animationSpec = spring(dampingRatio = 0.88f, stiffness = 420f)
            ),
            exit = fadeOut(tween(280)) + slideOutVertically(
                targetOffsetY = { it / 6 },
                animationSpec = tween(240)
            ),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = if (isLandscape) 0.82f else 0.90f)
                            )
                        )
                    )
                    .navigationBarsPadding()
                    .padding(
                        horizontal = if (isLandscape) 24.dp else 18.dp,
                        vertical = if (isLandscape) 8.dp else 14.dp
                    )
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (showVideo && qualityBadges.hasAny) {
                        MediaQualityBadgeRow(
                            badges = qualityBadges,
                            modifier = Modifier.padding(bottom = 4.dp)
                        )
                    }
                    Text(
                        text = track.title,
                        style = if (isLandscape) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = titleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (showArtistName && track.subtitle.isNotBlank()) {
                        Text(
                            text = track.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.height(if (isLandscape) 6.dp else 10.dp))

                // Ultra-slim (1/3 height) silky 120FPS Canvas progress bar
                UltraSlimProgressBar(
                    playbackAnchorFlow = playbackAnchorFlow,
                    accentColor = accentColor,
                    isVisible = effectiveControlsVisible,
                    onScrubStateChanged = { scrubbing ->
                        isScrubbing = scrubbing
                        registerInteraction()
                    },
                    onSeekTo = { pos ->
                        registerInteraction()
                        onSeekTo(pos)
                    }
                )

                Spacer(modifier = Modifier.height(if (isLandscape) 4.dp else 8.dp))

                // Minimal transport controls: Left = Lossless PNG Frame Capture (video mode), Center = Play/Pause, Right = Repeat
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    if (showVideo) {
                        val captureBg by animateColorAsState(
                            targetValue = if (capturePulse) AccentCyan.copy(alpha = 0.28f) else Color.Transparent,
                            animationSpec = tween(120),
                            label = "captureBtnBg"
                        )
                        val captureTint by animateColorAsState(
                            targetValue = if (capturePulse) AccentCyan else TextSecondary,
                            animationSpec = tween(120),
                            label = "captureBtnTint"
                        )
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = if (isLandscape) 24.dp else 20.dp)
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(captureBg)
                                .clickable {
                                    val livePosMs = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    capturePulse = true
                                    registerInteraction()
                                    onCaptureFrame(
                                        FrameCaptureRequest(
                                            videoUri = track.uriForMode(PlaybackMode.VIDEO),
                                            title = track.title,
                                            positionMs = livePosMs,
                                            zoomScale = effectiveZoom,
                                            panOffsetX = panOffsetX,
                                            panOffsetY = panOffsetY,
                                            stageWidthPx = stageSize.width.toFloat(),
                                            stageHeightPx = stageSize.height.toFloat(),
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
                                tint = captureTint,
                                modifier = Modifier.size(if (isLandscape) 22.dp else 24.dp)
                            )
                        }
                    }

                    val playBtnSize = if (isLandscape) 48.dp else 58.dp
                    Surface(
                        shape = RoundedCornerShape(playBtnCorner),
                        color = AccentCyan,
                        modifier = Modifier
                            .size(playBtnSize)
                            .clip(RoundedCornerShape(playBtnCorner))
                            .clickable {
                                registerInteraction()
                                onTogglePlayPause()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            AnimatedContent(
                                targetState = isPlaying,
                                transitionSpec = {
                                    (scaleIn(spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium)) + fadeIn(tween(90))) togetherWith
                                        (scaleOut(targetScale = 0.72f) + fadeOut(tween(90)))
                                },
                                label = "playPauseIcon"
                            ) { playing ->
                                Icon(
                                    imageVector = if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (playing) "一時停止" else "再生",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isLandscape) 28.dp else 34.dp)
                                )
                            }
                        }
                    }

                    val isRepeatActive = repeatMode != Player.REPEAT_MODE_OFF
                    val repeatIcon = if (repeatMode == Player.REPEAT_MODE_ONE) {
                        Icons.Rounded.RepeatOne
                    } else {
                        Icons.Rounded.Repeat
                    }
                    val repeatBg by animateColorAsState(
                        targetValue = if (isRepeatActive) AccentCyan.copy(alpha = 0.20f) else Color.Transparent,
                        animationSpec = tween(160),
                        label = "repeatBg"
                    )
                    val repeatTint by animateColorAsState(
                        targetValue = if (isRepeatActive) AccentCyan else TextSecondary,
                        animationSpec = tween(160),
                        label = "repeatTint"
                    )

                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = if (isLandscape) 24.dp else 20.dp)
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(repeatBg)
                            .clickable {
                                registerInteraction()
                                onCycleRepeat()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = repeatIcon,
                            contentDescription = "連続再生",
                            tint = repeatTint,
                            modifier = Modifier.size(if (isLandscape) 22.dp else 24.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AdjacentTrackPreviewStage(
    track: LibraryTrack,
    preferVideoThumb: Boolean,
    showVideoThumbnails: Boolean,
    artSize: Dp,
    modifier: Modifier = Modifier
) {
    val useVideoThumb = (preferVideoThumb && track.hasVideo) || track.audioItem == null
    val uri = when {
        useVideoThumb && !showVideoThumbnails -> null
        useVideoThumb -> track.uriForMode(PlaybackMode.VIDEO)
        else -> track.uriForMode(PlaybackMode.AUDIO)
    }
    val fallbackUri = if (!useVideoThumb && showVideoThumbnails) track.videoItem?.uriString else null
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        MediaThumbnail(
            uriString = uri,
            albumId = track.audioItem?.albumId,
            isVideo = useVideoThumb,
            size = artSize,
            cornerRadius = 22.dp,
            highResolution = true,
            fallbackUriString = fallbackUri
        )
    }
}

@Composable
private fun UltraSlimProgressBar(
    playbackAnchorFlow: StateFlow<PlaybackAnchor>,
    accentColor: Color,
    isVisible: Boolean,
    onScrubStateChanged: (Boolean) -> Unit,
    onSeekTo: (Long) -> Unit
) {
    val anchor by playbackAnchorFlow.collectAsStateWithLifecycle()
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var liveFraction by remember { mutableFloatStateOf(0f) }
    var livePositionMs by remember { mutableLongStateOf(0L) }
    var barWidthPx by remember { mutableFloatStateOf(1f) }

    LaunchedEffect(anchor, isVisible, isDragging) {
        val dur = anchor.durationMs
        if (dur <= 0L) {
            liveFraction = 0f
            livePositionMs = 0L
            return@LaunchedEffect
        }
        if (isDragging) return@LaunchedEffect

        if (!anchor.isPlaying || !isVisible) {
            val pos = anchor.positionMs.coerceIn(0L, dur)
            livePositionMs = pos
            liveFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            return@LaunchedEffect
        }

        while (true) {
            withFrameMillis {
                val elapsed = (SystemClock.elapsedRealtime() - anchor.anchorElapsedMs).coerceAtLeast(0L)
                val interpolated = (anchor.positionMs + elapsed).coerceIn(0L, dur)
                livePositionMs = interpolated
                liveFraction = (interpolated.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
        }
    }

    val activeFraction = if (isDragging) dragFraction else liveFraction
    val displayedMs = if (isDragging) {
        (dragFraction * anchor.durationMs).roundToLong().coerceIn(0L, anchor.durationMs)
    } else {
        livePositionMs
    }

    val trackThickness by animateDpAsState(
        targetValue = if (isDragging) 4.dp else 2.5.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "barThickness"
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (isDragging) 6.dp else 3.5.dp,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
        label = "thumbRadius"
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .onSizeChanged { barWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(anchor.durationMs) {
                    detectTapGestures { offset ->
                        if (anchor.durationMs > 0L) {
                            val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                            liveFraction = frac
                            val targetMs = (frac * anchor.durationMs).roundToLong()
                            livePositionMs = targetMs
                            onSeekTo(targetMs)
                        }
                    }
                }
                .pointerInput(anchor.durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { startOffset ->
                            if (anchor.durationMs > 0L) {
                                isDragging = true
                                dragFraction = (startOffset.x / barWidthPx).coerceIn(0f, 1f)
                                onScrubStateChanged(true)
                            }
                        },
                        onDragEnd = {
                            if (isDragging) {
                                val targetMs = (dragFraction * anchor.durationMs).roundToLong()
                                liveFraction = dragFraction
                                livePositionMs = targetMs
                                isDragging = false
                                onScrubStateChanged(false)
                                onSeekTo(targetMs)
                            }
                        },
                        onDragCancel = {
                            if (isDragging) {
                                isDragging = false
                                onScrubStateChanged(false)
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            if (anchor.durationMs > 0L) {
                                change.consume()
                                dragFraction = (change.position.x / barWidthPx).coerceIn(0f, 1f)
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
            ) {
                val cy = size.height / 2f
                val stroke = trackThickness.toPx()
                val progressX = (size.width * activeFraction).coerceIn(0f, size.width)

                drawLine(
                    color = Color.White.copy(alpha = 0.22f),
                    start = Offset(0f, cy),
                    end = Offset(size.width, cy),
                    strokeWidth = stroke,
                    cap = StrokeCap.Round
                )
                if (progressX > 0f) {
                    drawLine(
                        color = accentColor,
                        start = Offset(0f, cy),
                        end = Offset(progressX, cy),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round
                    )
                }
                drawCircle(
                    color = accentColor,
                    radius = thumbRadius.toPx(),
                    center = Offset(progressX, cy)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatDurationMs(displayedMs),
                fontSize = 10.sp,
                color = TextSecondary
            )
            Text(
                text = formatDurationMs(anchor.durationMs),
                fontSize = 10.sp,
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun SlidingModeToggle(
    currentMode: PlaybackMode,
    isPaired: Boolean,
    onSelectMode: (PlaybackMode) -> Unit
) {
    val isVideo = currentMode == PlaybackMode.VIDEO
    val activeColor by animateColorAsState(
        targetValue = if (isVideo) VideoRed else SongBlue,
        animationSpec = tween(durationMillis = 180),
        label = "toggleAccentColor"
    )
    val nextMode = if (isVideo) PlaybackMode.AUDIO else PlaybackMode.VIDEO

    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(activeColor.copy(alpha = 0.22f))
            .border(0.75.dp, activeColor.copy(alpha = 0.85f), RoundedCornerShape(22.dp))
            .clickable { onSelectMode(nextMode) }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = if (isVideo) Icons.Rounded.Movie else Icons.Rounded.MusicNote,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = if (isVideo) "動画" else if (isPaired) "曲" else "音声",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White
        )
        Icon(
            imageVector = Icons.Rounded.SwapHoriz,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.82f),
            modifier = Modifier.size(14.dp)
        )
    }
}

/**
 * Zero-copy hardware overlay SurfaceView host:
 * - Bypasses TextureView's GLES SurfaceTexture copy so MediaCodec outputs full native resolution
 *   and true 10-bit HDR10 / HDR10+ / Dolby Vision directly to SurfaceFlinger HWC overlay
 * - Avoids redundant surface rebinds across unrelated UI recompositions
 * - Detaches cleanly without touching AudioTrack or causing audio dropouts
 */
@Composable
private fun DirectSurfaceVideoHost(
    player: Player,
    rebindNonce: Int,
    modifier: Modifier = Modifier
) {
    var surfaceViewRef by remember { mutableStateOf<SurfaceView?>(null) }
    var boundPlayerRef by remember { mutableStateOf<Player?>(null) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            SurfaceView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                player.setVideoSurfaceView(this)
                surfaceViewRef = this
                boundPlayerRef = player
            }
        },
        update = { view ->
            if (boundPlayerRef !== player) {
                player.setVideoSurfaceView(view)
                boundPlayerRef = player
            }
        }
    )

    LaunchedEffect(player, rebindNonce) {
        if (rebindNonce > 0) {
            val sv = surfaceViewRef ?: return@LaunchedEffect
            player.clearVideoSurfaceView(sv)
            player.setVideoSurfaceView(sv)
            boundPlayerRef = player
        }
    }

    DisposableEffect(player) {
        onDispose {
            surfaceViewRef?.let { sv ->
                player.clearVideoSurfaceView(sv)
            }
            if (boundPlayerRef === player) {
                boundPlayerRef = null
            }
        }
    }
}

/**
 * Lightweight direct TextureView host:
 * - Used during GPU pinch-zoom (up to 10x), pan, horizontal swipe carousel, and sheet transitions
 * - Rebinds surface when paired Audio -> Video player swap completes so video never stays blank
 * - Detaches cleanly without touching AudioTrack or causing audio dropouts
 */
@Composable
private fun TextureVideoHost(
    player: Player,
    rebindNonce: Int,
    modifier: Modifier = Modifier
) {
    var textureViewRef by remember { mutableStateOf<TextureView?>(null) }
    var boundPlayerRef by remember { mutableStateOf<Player?>(null) }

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
                boundPlayerRef = player
            }
        },
        update = { view ->
            if (boundPlayerRef !== player) {
                player.setVideoTextureView(view)
                boundPlayerRef = player
            }
        }
    )

    LaunchedEffect(player, rebindNonce) {
        if (rebindNonce > 0) {
            val tv = textureViewRef ?: return@LaunchedEffect
            player.clearVideoTextureView(tv)
            player.setVideoTextureView(tv)
            boundPlayerRef = player
        }
    }

    DisposableEffect(player) {
        onDispose {
            textureViewRef?.let { tv ->
                player.clearVideoTextureView(tv)
            }
            if (boundPlayerRef === player) {
                boundPlayerRef = null
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
