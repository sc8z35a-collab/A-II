package com.aii.player.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceVariantDark
import com.aii.player.ui.theme.TextSecondary

private val VideoRowShape = RoundedCornerShape(14.dp)
private val AccentStripShape = RoundedCornerShape(999.dp)
private val LabeledVideoRowColor = AccentCyan.copy(alpha = 0.14f)

/**
 * Video library screen without checkboxes: long-press any video row to toggle its
 * "Song" registration with haptic feedback, pull down from the top to refresh.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideosScreen(
    videos: List<VideoItem>,
    audios: List<AudioItem>,
    labeledVideoUris: Set<String>,
    pairs: List<MediaPair>,
    isScanning: Boolean,
    hasPermission: Boolean,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    nestedScrollConnection: NestedScrollConnection,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onToggleSongLabel: (videoUri: String, checked: Boolean) -> Unit,
    onPlayVideo: (VideoItem) -> Unit,
    onLinkVideoToAudio: (VideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val audioByUri = remember(audios) { audios.associateBy { it.uriString } }
    val pairByVideoUri = remember(pairs) { pairs.associateBy { it.videoUri } }

    if (!hasPermission) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Button(
                onClick = onRequestPermission,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentCyan,
                    contentColor = Color.White
                )
            ) {
                Text("許可")
            }
        }
        return
    }

    val pullRefreshState = rememberPullToRefreshState()

    PullToRefreshBox(
        isRefreshing = isScanning,
        onRefresh = onRefresh,
        state = pullRefreshState,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = pullRefreshState,
                isRefreshing = isScanning,
                containerColor = SurfaceVariantDark,
                color = AccentCyan,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topContentPadding)
            )
        },
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(nestedScrollConnection)
    ) {
        if (videos.isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = topContentPadding, bottom = bottomContentPadding)
            ) {
                item(key = "empty_zero") {
                    Box(
                        modifier = Modifier.fillParentMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "0件",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextSecondary
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 10.dp,
                    end = 10.dp,
                    top = topContentPadding + 2.dp,
                    bottom = bottomContentPadding + 16.dp
                ),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                items(
                    items = videos,
                    key = { it.uriString },
                    contentType = { "video_row" }
                ) { video ->
                    val pair = pairByVideoUri[video.uriString]
                    val pairedAudioTitle = pair?.let { audioByUri[it.audioUri]?.title }
                    val isRegistered = (video.uriString in labeledVideoUris) || (pair != null)

                    VideoRow(
                        video = video,
                        isRegistered = isRegistered,
                        pairedAudioTitle = pairedAudioTitle,
                        onLongPressToggle = {
                            onToggleSongLabel(video.uriString, !isRegistered)
                        },
                        onPlay = { onPlayVideo(video) },
                        onLink = { onLinkVideoToAudio(video) },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoRow(
    video: VideoItem,
    isRegistered: Boolean,
    pairedAudioTitle: String?,
    onLongPressToggle: () -> Unit,
    onPlay: () -> Unit,
    onLink: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val bgColor by animateColorAsState(
        targetValue = if (isRegistered) LabeledVideoRowColor else SurfaceDark,
        animationSpec = tween(durationMillis = 150),
        label = "videoRowBg"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(VideoRowShape)
            .background(bgColor)
            .combinedClickable(
                onClick = onPlay,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPressToggle()
                }
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(34.dp)
                .clip(AccentStripShape)
                .background(if (isRegistered) AccentCyan else Color.Transparent)
        )
        Spacer(modifier = Modifier.width(8.dp))
        MediaThumbnail(
            uriString = video.uriString,
            isVideo = true,
            size = 52.dp,
            cornerRadius = 10.dp
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isRegistered) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = video.durationText,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (pairedAudioTitle != null) {
                Text(
                    text = pairedAudioTitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentRose,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        IconButton(
            onClick = onLink,
            modifier = Modifier.size(36.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(if (pairedAudioTitle != null) AccentCyan.copy(alpha = 0.20f) else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.SwapHoriz,
                    contentDescription = "リンク",
                    tint = if (pairedAudioTitle != null) AccentCyan else TextSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}
