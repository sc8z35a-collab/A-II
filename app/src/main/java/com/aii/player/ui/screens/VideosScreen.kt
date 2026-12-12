package com.aii.player.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.unit.sp
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed

private val VideoRowShape = RoundedCornerShape(12.dp)
private val VideoGridShape = RoundedCornerShape(10.dp)
private val VideoBadgeShape = RoundedCornerShape(5.dp)
private val AccentStripShape = RoundedCornerShape(999.dp)
private val LabeledVideoRowColor = AccentCyan.copy(alpha = 0.10f)

/**
 * Pure OLED black Video library screen:
 * - Video titles in bright readable VideoRed (never invisible black!)
 * - No link icon buttons on rows (long-press opens link or small unlink confirmation)
 * - Linked videos display "リンク済" badge + paired song title in SongBlue
 * - Respects showVideoThumbnails toggle
 * - Supports both standard list and 24-item portrait 4-column dense grid view ("一覧")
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
    isDenseGridMode: Boolean,
    showVideoThumbnails: Boolean,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    nestedScrollConnection: NestedScrollConnection,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onPlayVideo: (VideoItem) -> Unit,
    onLongPressVideo: (VideoItem) -> Unit,
    headerContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val audioByUri = remember(audios) { audios.associateBy { it.uriString } }
    val pairByVideoUri = remember(pairs) { pairs.associateBy { it.videoUri } }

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
                    containerColor = AccentCyan,
                    contentColor = Color.White
                )
            ) {
                Text("許可", color = Color.White)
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
                containerColor = BgDark,
                color = AccentCyan,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = topContentPadding)
            )
        },
        modifier = modifier
            .fillMaxSize()
            .background(BgDark)
            .nestedScroll(nestedScrollConnection)
    ) {
        if (videos.isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = topContentPadding, bottom = bottomContentPadding)
            ) {
                if (headerContent != null) {
                    item(key = "header_empty") { headerContent() }
                }
                item(key = "empty_zero") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(360.dp),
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
        } else if (isDenseGridMode) {
            // 4 columns x ~6 rows = 24 videos visible at once in portrait
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 6.dp,
                    end = 6.dp,
                    top = topContentPadding + 2.dp,
                    bottom = bottomContentPadding + 12.dp
                ),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (headerContent != null) {
                    item(key = "grid_header", span = { GridItemSpan(maxLineSpan) }) {
                        headerContent()
                    }
                }
                gridItems(
                    items = videos,
                    key = { it.uriString },
                    contentType = { "video_grid" }
                ) { video ->
                    val pair = pairByVideoUri[video.uriString]
                    val isRegistered = (video.uriString in labeledVideoUris) || (pair != null)
                    VideoGridTile(
                        video = video,
                        isPaired = pair != null,
                        isRegistered = isRegistered,
                        showVideoThumbnails = showVideoThumbnails,
                        onPlay = { onPlayVideo(video) },
                        onLongPress = { onLongPressVideo(video) },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 8.dp,
                    end = 8.dp,
                    top = topContentPadding + 2.dp,
                    bottom = bottomContentPadding + 14.dp
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (headerContent != null) {
                    item(key = "list_header") { headerContent() }
                }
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
                        isPaired = pair != null,
                        isRegistered = isRegistered,
                        pairedAudioTitle = pairedAudioTitle,
                        showVideoThumbnails = showVideoThumbnails,
                        onLongPress = { onLongPressVideo(video) },
                        onPlay = { onPlayVideo(video) },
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
    isPaired: Boolean,
    isRegistered: Boolean,
    pairedAudioTitle: String?,
    showVideoThumbnails: Boolean,
    onLongPress: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val bgColor by animateColorAsState(
        targetValue = if (isRegistered) LabeledVideoRowColor else BgDark,
        animationSpec = tween(durationMillis = 150),
        label = "videoRowBg"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(VideoRowShape)
            .background(bgColor)
            .border(0.5.dp, if (isPaired) SongBlue.copy(alpha = 0.45f) else SurfaceHairline, VideoRowShape)
            .combinedClickable(
                onClick = onPlay,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                }
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isRegistered) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(30.dp)
                    .clip(AccentStripShape)
                    .background(if (isPaired) SongBlue else VideoRed)
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        if (showVideoThumbnails) {
            MediaThumbnail(
                uriString = video.uriString,
                isVideo = true,
                size = 50.dp,
                cornerRadius = 9.dp
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isRegistered) FontWeight.SemiBold else FontWeight.Medium,
                color = VideoRed,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isPaired) {
                    Text(
                        text = "リンク済",
                        color = SongBlue,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(VideoBadgeShape)
                            .background(SongBlue.copy(alpha = 0.18f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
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
                        color = SongBlue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoGridTile(
    video: VideoItem,
    isPaired: Boolean,
    isRegistered: Boolean,
    showVideoThumbnails: Boolean,
    onPlay: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(VideoGridShape)
            .background(if (isRegistered) LabeledVideoRowColor else BgDark)
            .border(0.5.dp, if (isPaired) SongBlue.copy(alpha = 0.5f) else SurfaceHairline, VideoGridShape)
            .combinedClickable(
                onClick = onPlay,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                }
            )
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (showVideoThumbnails) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp),
                contentAlignment = Alignment.Center
            ) {
                MediaThumbnail(
                    uriString = video.uriString,
                    isVideo = true,
                    size = 74.dp,
                    cornerRadius = 7.dp,
                    modifier = Modifier.fillMaxSize()
                )
                if (isPaired) {
                    Text(
                        text = "リンク済",
                        fontSize = 8.sp,
                        lineHeight = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .clip(VideoBadgeShape)
                            .background(AccentCyan.copy(alpha = 0.85f))
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
        }
        Text(
            text = video.title,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Medium,
            color = VideoRed,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .height(25.dp)
        )
    }
}
