package com.aii.player.ui.components

import android.os.SystemClock
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.PlaybackMode
import com.aii.player.playback.PlaybackAnchor
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed
import kotlin.math.abs
import kotlin.math.hypot
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private val MiniBarShape = RoundedCornerShape(14.dp)

private enum class MiniDragAxis {
    NONE,
    HORIZONTAL,
    VERTICAL
}

/**
 * Silky 120FPS minimized audio bar:
 * - Horizontal drag tracks the finger 1:1 with live adjacent track carousel previews:
 *   swipe RIGHT -> previous track, swipe LEFT -> next track, velocity-matched glide with 0 skipped frames.
 * - Vertical drag UP tracks the finger 1:1 to smoothly pull open the fullscreen player sheet.
 * - Tap opens fullscreen player smoothly; Play/Pause is the sole action button.
 */
@Composable
fun MiniPlayerBar(
    track: LibraryTrack,
    previousTrack: LibraryTrack?,
    nextTrack: LibraryTrack?,
    mode: PlaybackMode,
    isPlaying: Boolean,
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    playbackAnchorFlow: StateFlow<PlaybackAnchor>,
    onExpand: () -> Unit,
    onVerticalDragStart: () -> Unit,
    onVerticalDragDelta: (Float) -> Unit,
    onVerticalDragEnd: (velocityY: Float) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var slotWidthPx by remember { mutableFloatStateOf(1f) }
    var swipeOffsetX by remember { mutableFloatStateOf(0f) }
    var horizontalAnimJob by remember { mutableStateOf<Job?>(null) }

    val latestPrev by rememberUpdatedState(previousTrack)
    val latestNext by rememberUpdatedState(nextTrack)
    val latestExpand by rememberUpdatedState(onExpand)
    val latestVStart by rememberUpdatedState(onVerticalDragStart)
    val latestVDelta by rememberUpdatedState(onVerticalDragDelta)
    val latestVEnd by rememberUpdatedState(onVerticalDragEnd)
    val latestSkipNext by rememberUpdatedState(onSkipNext)
    val latestSkipPrev by rememberUpdatedState(onSkipPrevious)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .clip(MiniBarShape),
        shape = MiniBarShape,
        color = BgDark,
        border = BorderStroke(0.5.dp, SurfaceHairline),
        tonalElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Swipeable 3-slot carousel + tap/vertical-expand target
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clipToBounds()
                        .onSizeChanged { slotWidthPx = it.width.toFloat().coerceAtLeast(1f) }
                        .pointerInput(Unit) {
                            val touchSlop = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val velocityTracker = VelocityTracker()
                                velocityTracker.addPosition(down.uptimeMillis, down.position)

                                var axis = MiniDragAxis.NONE
                                var totalDx = 0f
                                var totalDy = 0f
                                var canceled = false

                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id }
                                        ?: event.changes.firstOrNull()
                                        ?: break

                                    if (!change.pressed) {
                                        if (axis != MiniDragAxis.NONE) {
                                            change.consume()
                                        }
                                        break
                                    }

                                    val delta = change.positionChange()
                                    if (delta == Offset.Zero) continue

                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    totalDx += delta.x
                                    totalDy += delta.y

                                    if (axis == MiniDragAxis.NONE && hypot(totalDx, totalDy) > touchSlop) {
                                        axis = if (abs(totalDx) >= abs(totalDy)) {
                                            horizontalAnimJob?.cancel()
                                            MiniDragAxis.HORIZONTAL
                                        } else {
                                            latestVStart()
                                            MiniDragAxis.VERTICAL
                                        }
                                    }

                                    when (axis) {
                                        MiniDragAxis.HORIZONTAL -> {
                                            change.consume()
                                            val rawNext = swipeOffsetX + delta.x
                                            val hasPrev = latestPrev != null
                                            val hasNext = latestNext != null
                                            swipeOffsetX = when {
                                                rawNext > 0f && !hasPrev -> (swipeOffsetX + delta.x * 0.22f).coerceIn(0f, slotWidthPx * 0.25f)
                                                rawNext < 0f && !hasNext -> (swipeOffsetX + delta.x * 0.22f).coerceIn(-slotWidthPx * 0.25f, 0f)
                                                else -> rawNext.coerceIn(-slotWidthPx, slotWidthPx)
                                            }
                                        }
                                        MiniDragAxis.VERTICAL -> {
                                            change.consume()
                                            latestVDelta(delta.y)
                                        }
                                        MiniDragAxis.NONE -> {
                                            if (change.isConsumed) {
                                                canceled = true
                                                break
                                            }
                                        }
                                    }
                                }

                                val velocity = velocityTracker.calculateVelocity()
                                when (axis) {
                                    MiniDragAxis.NONE -> {
                                        if (!canceled) {
                                            latestExpand()
                                        }
                                    }
                                    MiniDragAxis.VERTICAL -> {
                                        latestVEnd(velocity.y)
                                    }
                                    MiniDragAxis.HORIZONTAL -> {
                                        val w = slotWidthPx.coerceAtLeast(1f)
                                        val vx = velocity.x
                                        val currentX = swipeOffsetX
                                        val commitNext = latestNext != null &&
                                            (vx < -480f || (vx <= 220f && currentX < -w * 0.26f))
                                        val commitPrev = latestPrev != null &&
                                            (vx > 480f || (vx >= -220f && currentX > w * 0.26f))

                                        horizontalAnimJob?.cancel()
                                        horizontalAnimJob = scope.launch {
                                            when {
                                                commitNext -> {
                                                    animate(
                                                        initialValue = currentX,
                                                        targetValue = -w,
                                                        initialVelocity = vx,
                                                        animationSpec = spring(
                                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                                            stiffness = 460f
                                                        )
                                                    ) { v, _ -> swipeOffsetX = v }
                                                    latestSkipNext()
                                                    swipeOffsetX = 0f
                                                }
                                                commitPrev -> {
                                                    animate(
                                                        initialValue = currentX,
                                                        targetValue = w,
                                                        initialVelocity = vx,
                                                        animationSpec = spring(
                                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                                            stiffness = 460f
                                                        )
                                                    ) { v, _ -> swipeOffsetX = v }
                                                    latestSkipPrev()
                                                    swipeOffsetX = 0f
                                                }
                                                else -> {
                                                    animate(
                                                        initialValue = currentX,
                                                        targetValue = 0f,
                                                        initialVelocity = vx,
                                                        animationSpec = spring(
                                                            dampingRatio = 0.86f,
                                                            stiffness = 460f
                                                        )
                                                    ) { v, _ -> swipeOffsetX = v }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                ) {
                    val showPrevPreview by remember { derivedStateOf { swipeOffsetX > 1f } }
                    val showNextPreview by remember { derivedStateOf { swipeOffsetX < -1f } }

                    // Previous track peeking in smoothly when dragging right
                    if (showPrevPreview && previousTrack != null) {
                        MiniTrackRowContent(
                            track = previousTrack,
                            mode = mode,
                            showArtistName = showArtistName,
                            showVideoThumbnails = showVideoThumbnails,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    translationX = swipeOffsetX - slotWidthPx
                                }
                        )
                    }

                    // Active current track
                    MiniTrackRowContent(
                        track = track,
                        mode = mode,
                        showArtistName = showArtistName,
                        showVideoThumbnails = showVideoThumbnails,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                translationX = swipeOffsetX
                            }
                    )

                    // Next track peeking in smoothly when dragging left
                    if (showNextPreview && nextTrack != null) {
                        MiniTrackRowContent(
                            track = nextTrack,
                            mode = mode,
                            showArtistName = showArtistName,
                            showVideoThumbnails = showVideoThumbnails,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    translationX = swipeOffsetX + slotWidthPx
                                }
                        )
                    }
                }

                IconButton(onClick = onTogglePlayPause) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "一時停止" else "再生",
                        tint = AccentCyan
                    )
                }
            }
            SmoothMiniProgressLine(
                playbackAnchorFlow = playbackAnchorFlow,
                color = if (mode == PlaybackMode.VIDEO || track.audioItem == null) VideoRed else AccentCyan
            )
        }
    }
}

@Composable
private fun MiniTrackRowContent(
    track: LibraryTrack,
    mode: PlaybackMode,
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    modifier: Modifier = Modifier
) {
    val showVideoThumb = (mode == PlaybackMode.VIDEO && track.hasVideo) || track.audioItem == null
    val titleColor = if (showVideoThumb) VideoRed else SongBlue
    val renderThumb = !showVideoThumb || showVideoThumbnails

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (renderThumb) {
            MediaThumbnail(
                uriString = track.uriForMode(if (showVideoThumb) PlaybackMode.VIDEO else PlaybackMode.AUDIO),
                albumId = track.audioItem?.albumId,
                isVideo = showVideoThumb,
                size = 40.dp,
                cornerRadius = 8.dp,
                fallbackUriString = if (!showVideoThumb && showVideoThumbnails) track.videoItem?.uriString else null
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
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
    }
}

@Composable
private fun SmoothMiniProgressLine(
    playbackAnchorFlow: StateFlow<PlaybackAnchor>,
    color: Color
) {
    val anchor by playbackAnchorFlow.collectAsStateWithLifecycle()
    var fraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(anchor) {
        val dur = anchor.durationMs
        if (dur <= 0L) {
            fraction = 0f
            return@LaunchedEffect
        }
        if (!anchor.isPlaying) {
            fraction = (anchor.positionMs.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            return@LaunchedEffect
        }
        while (true) {
            withFrameMillis {
                val elapsed = (SystemClock.elapsedRealtime() - anchor.anchorElapsedMs).coerceAtLeast(0L)
                val interpolated = (anchor.positionMs + elapsed).coerceAtMost(dur)
                fraction = (interpolated.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
        }
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp)
    ) {
        drawLine(
            color = BgDark,
            start = Offset(0f, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = size.height
        )
        if (fraction > 0f) {
            drawLine(
                color = color,
                start = Offset(0f, size.height / 2f),
                end = Offset(size.width * fraction, size.height / 2f),
                strokeWidth = size.height
            )
        }
    }
}
