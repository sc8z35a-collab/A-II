package com.aii.player.ui.screens

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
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
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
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
import com.aii.player.data.model.PlaybackMode
import com.aii.player.playback.PlaybackAnchor
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.components.formatDurationMs
import com.aii.player.ui.components.formatOffsetMs
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceVariantDark
import com.aii.player.ui.theme.TextSecondary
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

/**
 * Unified Portrait & Fullscreen Landscape Player:
 * - Portrait video fills 100% edge-to-edge width (0dp horizontal padding) preserving native aspect ratio
 * - Landscape video & audio use true fullscreen overlay layout with zero clipping or squishing
 * - Video pinch-to-zoom (1.0x - 3.5x), pan when zoomed, and double-tap zoom toggle
 * - 120FPS 3-slot continuous horizontal swipe carousel (left = next song/video, right = previous)
 * - Continuous vertical swipe (down OR up) driving parent sheet collapse while playback continues
 * - Auto-hides ALL UI overlays + system bars after 3.5s of inactivity during playback
 * - Ultra-slim 2.5dp Canvas progress bar with zero-IPC 120FPS frame interpolation
 * - Transport buttons strictly limited to Play/Pause and Continuous Play (Repeat)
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
    playbackAnchorFlow: StateFlow<PlaybackAnchor>,
    videoAspectRatioFlow: StateFlow<Float>,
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
    onOpenPairDialog: () -> Unit,
    onAdjustOffset: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val videoAspectRatio by videoAspectRatioFlow.collectAsStateWithLifecycle()
    val showVideo = mode == PlaybackMode.VIDEO && track.hasVideo && player != null

    var controlsVisible by remember { mutableStateOf(true) }
    var interactionNonce by remember { mutableIntStateOf(0) }
    var isScrubbing by remember { mutableStateOf(false) }
    var showOffsetControls by remember { mutableStateOf(false) }

    // Video pinch-to-zoom and pan state (reset when switching track or exiting video mode)
    var zoomScale by remember(track.trackId, showVideo) { mutableFloatStateOf(1f) }
    var panOffsetX by remember(track.trackId, showVideo) { mutableFloatStateOf(0f) }
    var panOffsetY by remember(track.trackId, showVideo) { mutableFloatStateOf(0f) }
    var isPinching by remember { mutableStateOf(false) }
    var stageSize by remember { mutableStateOf(IntSize.Zero) }

    // Smooth horizontal 3-slot carousel drag offset (updated synchronously at 120FPS)
    var horizontalDragX by remember { mutableFloatStateOf(0f) }
    var horizontalAnimJob by remember { mutableStateOf<Job?>(null) }

    val smoothZoom by animateFloatAsState(
        targetValue = zoomScale,
        animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f),
        label = "videoZoom"
    )
    val effectiveZoom = if (isPinching) zoomScale else smoothZoom

    fun registerInteraction() {
        interactionNonce++
        if (!controlsVisible) controlsVisible = true
    }

    // Auto-hide ALL UI & system bars after 3.5s of inactivity while playing (portrait, landscape, fullscreen)
    LaunchedEffect(controlsVisible, isPlaying, isFullyExpanded, interactionNonce, isScrubbing, showOffsetControls) {
        if (isFullyExpanded && controlsVisible && isPlaying && !isScrubbing && !showOffsetControls) {
            delay(3_500L)
            controlsVisible = false
        }
    }

    // Ensure controls reappear cleanly whenever sheet collapses or resumes expanding
    LaunchedEffect(isFullyExpanded) {
        if (!isFullyExpanded) {
            controlsVisible = true
        }
    }

    // Immersive system bars synchronized with controlsVisible only when fully expanded
    val activity = remember(context) { context.findActivity() }
    LaunchedEffect(controlsVisible, isFullyExpanded, activity) {
        val window = activity?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (isFullyExpanded && !controlsVisible) {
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

    val accentColor by animateColorAsState(
        targetValue = if (mode == PlaybackMode.VIDEO) AccentRose else AccentCyan,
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
                        controlsVisible = !controlsVisible
                        interactionNonce++
                    },
                    onDoubleTap = {
                        if (latestShowVideo) {
                            interactionNonce++
                            if (zoomScale > 1.05f) {
                                zoomScale = 1f
                                panOffsetX = 0f
                                panOffsetY = 0f
                            } else {
                                zoomScale = 1.75f
                            }
                        }
                    }
                )
            }
            // Unified multi-touch pinch-zoom + zoomed pan + silky 1:1 2-axis swipe gestures
            .pointerInput(track.trackId, showVideo) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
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
                            val newZoom = (zoomScale * zoomChange).coerceIn(1f, 3.5f)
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

                                if (axis == DragAxis.NONE && hypot(totalDx, totalDy) > touchSlop) {
                                    axis = if (abs(totalDx) >= abs(totalDy)) {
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

        // 1. Fullscreen / Edge-to-Edge 3-Slot Carousel Media Stage (zero layout jump on UI fade)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds(),
            contentAlignment = Alignment.Center
        ) {
            // Previous track/video sliding smoothly in from the left when swiping right
            if (showPrevPreview && previousTrack != null) {
                AdjacentTrackPreviewStage(
                    track = previousTrack,
                    preferVideoThumb = showVideo || previousTrack.audioItem == null,
                    artSize = artSize,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = horizontalDragX - stageW
                        }
                )
            }

            // Active track/video stage
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        translationX = horizontalDragX
                    },
                contentAlignment = Alignment.Center
            ) {
                val activePlayer = player
                if (mode == PlaybackMode.VIDEO && track.hasVideo && activePlayer != null) {
                    val ratio = videoAspectRatio.coerceIn(0.35f, 3.0f)
                    // Both portrait & landscape expand to 100% screen edges preserving exact native aspect ratio
                    val videoSizingModifier = if (ratio >= screenRatio) {
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(ratio)
                    } else {
                        Modifier
                            .fillMaxHeight()
                            .aspectRatio(ratio)
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBounds(),
                        contentAlignment = Alignment.Center
                    ) {
                        TextureVideoHost(
                            player = player,
                            modifier = videoSizingModifier.graphicsLayer {
                                scaleX = effectiveZoom
                                scaleY = effectiveZoom
                                translationX = panOffsetX
                                translationY = panOffsetY
                            }
                        )
                    }
                } else {
                    MediaThumbnail(
                        uriString = track.uriForMode(PlaybackMode.AUDIO),
                        albumId = track.audioItem?.albumId,
                        isVideo = track.audioItem == null,
                        size = artSize,
                        cornerRadius = 22.dp,
                        highResolution = true,
                        fallbackUriString = if (track.audioItem != null) track.videoItem?.uriString else null,
                        modifier = Modifier.graphicsLayer {
                            scaleX = artworkScale
                            scaleY = artworkScale
                        }
                    )
                }
            }

            // Next track/video sliding smoothly in from the right when swiping left
            if (showNextPreview && nextTrack != null) {
                AdjacentTrackPreviewStage(
                    track = nextTrack,
                    preferVideoThumb = showVideo || nextTrack.audioItem == null,
                    artSize = artSize,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationX = horizontalDragX + stageW
                        }
                )
            }
        }

        // 2. Top Overlay Controls (silky fade + subtle slide, auto-hides cleanly in portrait & landscape)
        AnimatedVisibility(
            visible = controlsVisible,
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
                            colors = listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent)
                        )
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = if (isLandscape) 6.dp else 10.dp)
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
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = SurfaceVariantDark.copy(alpha = 0.88f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(20.dp))
                                .clickable {
                                    registerInteraction()
                                    onOpenPairDialog()
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Rounded.SwapHoriz,
                                    contentDescription = null,
                                    tint = AccentCyan,
                                    modifier = Modifier.size(17.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("リンク", style = MaterialTheme.typography.labelMedium, color = Color.White)
                            }
                        }
                    }

                    IconButton(onClick = {
                        registerInteraction()
                        onOpenPairDialog()
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Tune,
                            contentDescription = "設定",
                            tint = if (track.isPaired) AccentCyan else TextSecondary
                        )
                    }
                }
            }
        }

        // 3. Bottom Overlay Controls (silky fade + subtle slide, ONLY Play/Pause & Continuous Play buttons)
        AnimatedVisibility(
            visible = controlsVisible,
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
                                Color.Black.copy(alpha = if (isLandscape) 0.78f else 0.86f)
                            )
                        )
                    )
                    .navigationBarsPadding()
                    .padding(
                        horizontal = if (isLandscape) 24.dp else 18.dp,
                        vertical = if (isLandscape) 8.dp else 14.dp
                    )
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = track.title,
                            style = if (isLandscape) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (track.subtitle.isNotBlank()) {
                            Text(
                                text = track.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (showVideo && zoomScale > 1.05f) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = SurfaceVariantDark.copy(alpha = 0.88f),
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    registerInteraction()
                                    zoomScale = 1f
                                    panOffsetX = 0f
                                    panOffsetY = 0f
                                }
                        ) {
                            Text(
                                text = String.format("%.1fx", zoomScale),
                                style = MaterialTheme.typography.labelSmall,
                                color = AccentCyan,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                    if (track.isPaired) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = SurfaceVariantDark.copy(alpha = 0.88f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable {
                                    registerInteraction()
                                    showOffsetControls = !showOffsetControls
                                }
                        ) {
                            Text(
                                text = formatOffsetMs(track.videoOffsetMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = AccentCyan,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = track.isPaired && showOffsetControls,
                    enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium)) + fadeIn(),
                    exit = shrinkVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium)) + fadeOut()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceDark.copy(alpha = 0.92f))
                            .padding(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { registerInteraction(); onAdjustOffset(track.videoOffsetMs - 500L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("-0.5s", style = MaterialTheme.typography.labelSmall) }
                        FilledTonalButton(
                            onClick = { registerInteraction(); onAdjustOffset(track.videoOffsetMs - 100L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("-0.1s", style = MaterialTheme.typography.labelSmall) }
                        FilledTonalButton(
                            onClick = { registerInteraction(); onAdjustOffset(0L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("0", style = MaterialTheme.typography.labelSmall) }
                        FilledTonalButton(
                            onClick = { registerInteraction(); onAdjustOffset(track.videoOffsetMs + 100L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("+0.1s", style = MaterialTheme.typography.labelSmall) }
                        FilledTonalButton(
                            onClick = { registerInteraction(); onAdjustOffset(track.videoOffsetMs + 500L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("+0.5s", style = MaterialTheme.typography.labelSmall) }
                    }
                }

                Spacer(modifier = Modifier.height(if (isLandscape) 6.dp else 10.dp))

                // Ultra-slim (1/3 height) silky 120FPS Canvas progress bar
                UltraSlimProgressBar(
                    playbackAnchorFlow = playbackAnchorFlow,
                    accentColor = accentColor,
                    isVisible = controlsVisible,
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

                // Minimal transport controls: ONLY Play/Pause (centered) and Continuous Play (Repeat)
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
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
    artSize: Dp,
    modifier: Modifier = Modifier
) {
    val useVideoThumb = (preferVideoThumb && track.hasVideo) || track.audioItem == null
    val uri = if (useVideoThumb) {
        track.uriForMode(PlaybackMode.VIDEO)
    } else {
        track.uriForMode(PlaybackMode.AUDIO)
    }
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
            fallbackUriString = if (!useVideoThumb) track.videoItem?.uriString else null
        )
    }
}

/**
 * Ultra-slim (1/3 of Material Slider height) Canvas progress bar with silky 120FPS
 * frame-synced local clock interpolation (0 Binder IPCs between 1Hz anchors, 0 frames drawn when UI auto-hides).
 */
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
                val pos = (anchor.positionMs + elapsed).coerceIn(0L, dur)
                livePositionMs = pos
                liveFraction = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
        }
    }

    val activeFraction = if (isDragging) dragFraction else liveFraction
    val displayedMs = if (isDragging && anchor.durationMs > 0L) {
        (dragFraction * anchor.durationMs).roundToLong()
    } else {
        livePositionMs
    }

    val trackThickness by animateDpAsState(
        targetValue = if (isDragging) 4.dp else 2.5.dp,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium),
        label = "barThickness"
    )
    val thumbRadius by animateDpAsState(
        targetValue = if (isDragging) 6.dp else 3.dp,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMedium),
        label = "thumbRadius"
    )

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
                .onSizeChanged { barWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                .pointerInput(anchor.durationMs) {
                    detectTapGestures { offset ->
                        if (anchor.durationMs > 0L) {
                            val frac = (offset.x / barWidthPx).coerceIn(0f, 1f)
                            liveFraction = frac
                            val target = (frac * anchor.durationMs).roundToLong()
                            livePositionMs = target
                            onSeekTo(target)
                        }
                    }
                }
                .pointerInput(anchor.durationMs) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (anchor.durationMs > 0L) {
                                isDragging = true
                                dragFraction = (offset.x / barWidthPx).coerceIn(0f, 1f)
                                onScrubStateChanged(true)
                            }
                        },
                        onDragEnd = {
                            if (isDragging) {
                                val target = (dragFraction * anchor.durationMs).roundToLong()
                                liveFraction = dragFraction
                                livePositionMs = target
                                isDragging = false
                                onScrubStateChanged(false)
                                onSeekTo(target)
                            }
                        },
                        onDragCancel = {
                            if (isDragging) {
                                isDragging = false
                                onScrubStateChanged(false)
                            }
                        },
                        onHorizontalDrag = { change, _ ->
                            if (isDragging) {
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
    val segmentWidth = 82.dp
    val indicatorOffset by animateDpAsState(
        targetValue = if (currentMode == PlaybackMode.AUDIO) 0.dp else segmentWidth,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 520f),
        label = "toggleIndicatorOffset"
    )
    val indicatorColor by animateColorAsState(
        targetValue = if (currentMode == PlaybackMode.AUDIO) AccentCyan else AccentRose,
        animationSpec = tween(durationMillis = 180),
        label = "toggleIndicatorColor"
    )

    Box(
        modifier = Modifier
            .width(segmentWidth * 2 + 6.dp)
            .height(36.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(SurfaceVariantDark.copy(alpha = 0.88f))
            .padding(3.dp)
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(indicatorOffset.roundToPx(), 0) }
                .width(segmentWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(19.dp))
                .background(indicatorColor)
        )

        Row(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(19.dp))
                    .clickable { onSelectMode(PlaybackMode.AUDIO) },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = if (currentMode == PlaybackMode.AUDIO) Color.White else TextSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = if (isPaired) "曲" else "音声",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (currentMode == PlaybackMode.AUDIO) FontWeight.Bold else FontWeight.Medium,
                        color = if (currentMode == PlaybackMode.AUDIO) Color.White else TextSecondary
                    )
                }
            }
            Box(
                modifier = Modifier
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(19.dp))
                    .clickable { onSelectMode(PlaybackMode.VIDEO) },
                contentAlignment = Alignment.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Movie,
                        contentDescription = null,
                        tint = if (currentMode == PlaybackMode.VIDEO) Color.White else TextSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "動画",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (currentMode == PlaybackMode.VIDEO) FontWeight.Bold else FontWeight.Medium,
                        color = if (currentMode == PlaybackMode.VIDEO) Color.White else TextSecondary
                    )
                }
            }
        }
    }
}

/**
 * Lightweight direct TextureView host:
 * - Fully supports GPU pinch-zoom, pan, clipping, and smooth animations without SurfaceView black-box glitches
 * - Detaches cleanly without touching AudioTrack or causing audio dropouts
 */
@Composable
private fun TextureVideoHost(
    player: Player,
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

    DisposableEffect(player) {
        onDispose {
            textureViewRef?.let { tv ->
                player.clearVideoTextureView(tv)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
