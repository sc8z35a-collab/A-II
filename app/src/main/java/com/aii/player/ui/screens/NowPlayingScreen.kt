package com.aii.player.ui.screens

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.aii.player.data.model.AudioSignalPathState
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.PlaybackMode
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.components.formatDurationMs
import com.aii.player.ui.components.formatOffsetMs
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceVariantDark
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VerifiedTeal

@OptIn(UnstableApi::class)
@Composable
fun NowPlayingScreen(
    track: LibraryTrack,
    mode: PlaybackMode,
    player: Player?,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    repeatMode: Int,
    shuffleEnabled: Boolean,
    signalPath: AudioSignalPathState,
    onCollapse: () -> Unit,
    onSwitchMode: (PlaybackMode) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipNext: () -> Unit,
    onSkipPrevious: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleShuffle: () -> Unit,
    onOpenPairDialog: () -> Unit,
    onAdjustOffset: (Long) -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showOffsetControls by remember { mutableStateOf(false) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val sliderValue = if (isDraggingSlider) {
        dragFraction
    } else if (durationMs > 0L) {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    val displayedPositionMs = if (isDraggingSlider && durationMs > 0L) {
        (dragFraction * durationMs).toLong()
    } else {
        positionMs
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BgDark)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Top Bar with YouTube Music style [ Song | Video ] pill toggle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onCollapse) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "閉じる", modifier = Modifier.size(30.dp))
            }

            if (track.hasVideo) {
                ModeSwitchPill(
                    currentMode = mode,
                    isPaired = track.isPaired,
                    onSelectMode = onSwitchMode
                )
            } else {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = SurfaceVariantDark,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .clickable(onClick = onOpenPairDialog)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Link,
                            contentDescription = null,
                            tint = AccentCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("MV動画をリンク", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            IconButton(onClick = onOpenPairDialog) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "ペアとオフセット設定",
                    tint = if (track.isPaired) AccentRose else TextSecondary
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Main visual area: Video surface OR Album artwork
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            if (mode == PlaybackMode.VIDEO && track.hasVideo && player != null) {
                VideoSurfaceHost(
                    player = player,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.Black)
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    MediaThumbnail(
                        uriString = track.uriForMode(PlaybackMode.AUDIO),
                        albumId = track.audioItem?.albumId,
                        isVideo = track.audioItem == null,
                        size = 270.dp,
                        cornerRadius = 22.dp
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        color = VerifiedTeal.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .clickable(onClick = onOpenDiagnostics)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Verified,
                                contentDescription = null,
                                tint = VerifiedTeal,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            val rateLabel = if (signalPath.audioTrackSampleRateHz > 0) {
                                "${signalPath.audioTrackSampleRateHz / 1000.0}kHz"
                            } else {
                                "素通し"
                            }
                            Text(
                                text = "DSP 0段 • Gain 1.00 • $rateLabel • ${signalPath.outputDeviceType}",
                                style = MaterialTheme.typography.labelSmall,
                                color = VerifiedTeal,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Track title & subtitle
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = when {
                        track.isPaired && mode == PlaybackMode.VIDEO ->
                            "ペア動画再生中 • オフセット ${formatOffsetMs(track.videoOffsetMs)}"
                        track.isPaired ->
                            "ペア音楽ファイル再生中 • ${track.subtitle}"
                        track.hasVideo && mode == PlaybackMode.AUDIO ->
                            "曲ラベル動画（音声のみ・画面オフ再生対応）"
                        else -> track.subtitle
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (mode == PlaybackMode.VIDEO) AccentRose else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (track.isPaired) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = SurfaceVariantDark,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showOffsetControls = !showOffsetControls }
                ) {
                    Text(
                        text = if (showOffsetControls) "ズレ補正を閉じる" else "ズレ補正",
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentCyan,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        // Quick inline offset tuner for paired Audio <-> Video tracks
        if (track.isPaired && showOffsetControls) {
            Spacer(modifier = Modifier.height(8.dp))
            Surface(
                color = SurfaceDark,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Text(
                        text = "切替ズレ補正: ${formatOffsetMs(track.videoOffsetMs)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentCyan
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilledTonalButton(
                            onClick = { onAdjustOffset(track.videoOffsetMs - 500L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("-0.5s", style = MaterialTheme.typography.labelSmall) }
                        FilledTonalButton(
                            onClick = { onAdjustOffset(track.videoOffsetMs - 100L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("-0.1s", style = MaterialTheme.typography.labelSmall) }
                        FilledTonalButton(
                            onClick = { onAdjustOffset(0L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("0", style = MaterialTheme.typography.labelSmall) }
                        FilledTonalButton(
                            onClick = { onAdjustOffset(track.videoOffsetMs + 100L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("+0.1s", style = MaterialTheme.typography.labelSmall) }
                        FilledTonalButton(
                            onClick = { onAdjustOffset(track.videoOffsetMs + 500L) },
                            modifier = Modifier.weight(1f)
                        ) { Text("+0.5s", style = MaterialTheme.typography.labelSmall) }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Seek bar
        Slider(
            value = sliderValue,
            onValueChange = { fraction ->
                isDraggingSlider = true
                dragFraction = fraction
            },
            onValueChangeFinished = {
                isDraggingSlider = false
                if (durationMs > 0L) {
                    onSeekTo((dragFraction * durationMs).toLong())
                }
            },
            colors = SliderDefaults.colors(
                thumbColor = if (mode == PlaybackMode.VIDEO) AccentRose else AccentCyan,
                activeTrackColor = if (mode == PlaybackMode.VIDEO) AccentRose else AccentCyan,
                inactiveTrackColor = SurfaceVariantDark
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = formatDurationMs(displayedPositionMs),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
            Text(
                text = formatDurationMs(durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Transport controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onToggleShuffle) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = "シャッフル",
                    tint = if (shuffleEnabled) AccentCyan else TextSecondary
                )
            }
            IconButton(onClick = onSkipPrevious, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "前の曲",
                    modifier = Modifier.size(34.dp)
                )
            }
            Surface(
                shape = CircleShape,
                color = if (mode == PlaybackMode.VIDEO) AccentRose else AccentCyan,
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onTogglePlayPause)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (isPlaying) "一時停止" else "再生",
                        tint = if (mode == PlaybackMode.VIDEO) Color.White else BgDark,
                        modifier = Modifier.size(38.dp)
                    )
                }
            }
            IconButton(onClick = onSkipNext, modifier = Modifier.size(48.dp)) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "次の曲",
                    modifier = Modifier.size(34.dp)
                )
            }
            IconButton(onClick = onCycleRepeat) {
                val (icon, tint) = when (repeatMode) {
                    Player.REPEAT_MODE_ONE -> Icons.Rounded.RepeatOne to AccentCyan
                    Player.REPEAT_MODE_ALL -> Icons.Rounded.Repeat to AccentCyan
                    else -> Icons.Rounded.Repeat to TextSecondary
                }
                Icon(imageVector = icon, contentDescription = "リピート", tint = tint)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
    }
}

@Composable
private fun ModeSwitchPill(
    currentMode: PlaybackMode,
    isPaired: Boolean,
    onSelectMode: (PlaybackMode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = SurfaceVariantDark
    ) {
        Row(modifier = Modifier.padding(4.dp)) {
            SegmentButton(
                label = if (isPaired) "曲" else "音声のみ",
                icon = Icons.Rounded.MusicNote,
                selected = currentMode == PlaybackMode.AUDIO,
                activeColor = AccentCyan,
                activeContentColor = BgDark,
                onClick = { onSelectMode(PlaybackMode.AUDIO) }
            )
            SegmentButton(
                label = "動画",
                icon = Icons.Rounded.Movie,
                selected = currentMode == PlaybackMode.VIDEO,
                activeColor = AccentRose,
                activeContentColor = Color.White,
                onClick = { onSelectMode(PlaybackMode.VIDEO) }
            )
        }
    }
}

@Composable
private fun SegmentButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    activeColor: Color,
    activeContentColor: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (selected) activeColor else Color.Transparent,
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) activeContentColor else TextSecondary,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) activeContentColor else TextSecondary
            )
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoSurfaceHost(
    player: Player,
    modifier: Modifier = Modifier
) {
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                this.player = player
                playerViewRef = this
            }
        },
        update = { view ->
            if (view.player !== player) {
                view.player = player
            }
        }
    )

    DisposableEffect(player) {
        onDispose {
            playerViewRef?.player = null
        }
    }
}
