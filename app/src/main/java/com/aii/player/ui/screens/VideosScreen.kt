package com.aii.player.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.ShortVideoClassifier
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed

private val VideoRowShape = RoundedCornerShape(8.dp)
private val VideoGridShape = RoundedCornerShape(5.dp)
private val VideoBadgeShape = RoundedCornerShape(3.dp)
private val AccentStripShape = RoundedCornerShape(999.dp)
private val LabeledVideoRowColor = AccentCyan.copy(alpha = 0.10f)
private val VideoTightTextStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))

/**
 * Pure OLED black Video library screen:
 * - When [groupShortsBelow] is true, displays horizontal/standard videos at the top
 *   and groups vertical Short videos cleanly underneath!
 * - Default dense grid shows 36 videos simultaneously on one screen (4 cols x 9 rows portrait / 9x4 landscape)
 * - Ultra-tight spacing and compact title/artist text maximize thumbnail area
 * - Displays total item count in small muted text at the very bottom of the list/grid
 * - Video titles in bright readable VideoRed, linked badge = "リンク済"
 * - Respects BOTH showArtistName (video artist / paired song artist) AND showVideoThumbnails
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
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    nestedScrollConnection: NestedScrollConnection,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onPlayVideo: (VideoItem) -> Unit,
    onLongPressVideo: (VideoItem) -> Unit,
    groupShortsBelow: Boolean = true,
    headerContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val audioByUri = remember(audios) { audios.associateBy { it.uriString } }
    val pairByVideoUri = remember(pairs) { pairs.associateBy { it.videoUri } }
    val (topVideos, bottomShortVideos) = remember(videos, groupShortsBelow) {
        if (groupShortsBelow) {
            ShortVideoClassifier.partitionLandscapeFirst(videos)
        } else {
            videos to emptyList()
        }
    }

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
            // Exact 36-item viewport grid: 4 columns x 9 rows (portrait) / 9 columns x 4 rows (landscape)
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                val isLandscape = maxWidth > maxHeight
                val columns = if (isLandscape) 9 else 4
                val rowsOnScreen = if (isLandscape) 4 else 9
                val rowSpacing = 1.5.dp
                val headerAllowance = if (headerContent != null) 38.dp else 0.dp
                val usableHeight = (maxHeight - topContentPadding - bottomContentPadding - headerAllowance)
                    .coerceAtLeast(360.dp)
                val tileHeight = ((usableHeight - rowSpacing * (rowsOnScreen - 1) - 2.dp) / rowsOnScreen)
                    .coerceIn(60.dp, 96.dp)

                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 1.5.dp,
                        end = 1.5.dp,
                        top = topContentPadding + 1.dp,
                        bottom = bottomContentPadding + 6.dp
                    ),
                    horizontalArrangement = Arrangement.spacedBy(1.5.dp),
                    verticalArrangement = Arrangement.spacedBy(rowSpacing)
                ) {
                    if (headerContent != null) {
                        item(key = "grid_header", span = { GridItemSpan(maxLineSpan) }) {
                            headerContent()
                        }
                    }
                    gridItems(
                        items = topVideos,
                        key = { it.uriString },
                        contentType = { "video_grid" }
                    ) { video ->
                        val pair = pairByVideoUri[video.uriString]
                        val pairedAudio = pair?.let { audioByUri[it.audioUri] }
                        val resolvedArtist = video.artist.ifBlank { pairedAudio?.artist.orEmpty() }
                        val isRegistered = (video.uriString in labeledVideoUris) || (pair != null)
                        VideoGridTile(
                            video = video,
                            artistName = resolvedArtist,
                            isPaired = pair != null,
                            isRegistered = isRegistered,
                            tileHeight = tileHeight,
                            showArtistName = showArtistName,
                            showVideoThumbnails = showVideoThumbnails,
                            onPlay = { onPlayVideo(video) },
                            onLongPress = { onLongPressVideo(video) },
                            modifier = Modifier.animateItem()
                        )
                    }
                    if (bottomShortVideos.isNotEmpty()) {
                        if (topVideos.isNotEmpty()) {
                            item(key = "shorts_grid_divider", span = { GridItemSpan(maxLineSpan) }) {
                                ShortsSectionDivider()
                            }
                        }
                        gridItems(
                            items = bottomShortVideos,
                            key = { "short:${it.uriString}" },
                            contentType = { "short_video_grid" }
                        ) { video ->
                            val pair = pairByVideoUri[video.uriString]
                            val pairedAudio = pair?.let { audioByUri[it.audioUri] }
                            val resolvedArtist = video.artist.ifBlank { pairedAudio?.artist.orEmpty() }
                            val isRegistered = (video.uriString in labeledVideoUris) || (pair != null)
                            VideoGridTile(
                                video = video,
                                artistName = resolvedArtist,
                                isPaired = pair != null,
                                isRegistered = isRegistered,
                                tileHeight = tileHeight,
                                showArtistName = showArtistName,
                                showVideoThumbnails = showVideoThumbnails,
                                onPlay = { onPlayVideo(video) },
                                onLongPress = { onLongPressVideo(video) },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                    item(key = "videos_count_footer", span = { GridItemSpan(maxLineSpan) }) {
                        VideosCountFooter(count = videos.size)
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 4.dp,
                    end = 4.dp,
                    top = topContentPadding + 1.dp,
                    bottom = bottomContentPadding + 8.dp
                ),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (headerContent != null) {
                    item(key = "list_header") { headerContent() }
                }
                items(
                    items = topVideos,
                    key = { it.uriString },
                    contentType = { "video_row" }
                ) { video ->
                    val pair = pairByVideoUri[video.uriString]
                    val pairedAudio = pair?.let { audioByUri[it.audioUri] }
                    val resolvedArtist = video.artist.ifBlank { pairedAudio?.artist.orEmpty() }
                    val isRegistered = (video.uriString in labeledVideoUris) || (pair != null)

                    VideoRow(
                        video = video,
                        artistName = resolvedArtist,
                        isPaired = pair != null,
                        isRegistered = isRegistered,
                        pairedAudioTitle = pairedAudio?.title,
                        showArtistName = showArtistName,
                        showVideoThumbnails = showVideoThumbnails,
                        onLongPress = { onLongPressVideo(video) },
                        onPlay = { onPlayVideo(video) },
                        modifier = Modifier.animateItem()
                    )
                }
                if (bottomShortVideos.isNotEmpty()) {
                    if (topVideos.isNotEmpty()) {
                        item(key = "shorts_list_divider") {
                            ShortsSectionDivider()
                        }
                    }
                    items(
                        items = bottomShortVideos,
                        key = { "short:${it.uriString}" },
                        contentType = { "short_video_row" }
                    ) { video ->
                        val pair = pairByVideoUri[video.uriString]
                        val pairedAudio = pair?.let { audioByUri[it.audioUri] }
                        val resolvedArtist = video.artist.ifBlank { pairedAudio?.artist.orEmpty() }
                        val isRegistered = (video.uriString in labeledVideoUris) || (pair != null)

                        VideoRow(
                            video = video,
                            artistName = resolvedArtist,
                            isPaired = pair != null,
                            isRegistered = isRegistered,
                            pairedAudioTitle = pairedAudio?.title,
                            showArtistName = showArtistName,
                            showVideoThumbnails = showVideoThumbnails,
                            onLongPress = { onLongPressVideo(video) },
                            onPlay = { onPlayVideo(video) },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
                item(key = "videos_count_footer") {
                    VideosCountFooter(count = videos.size)
                }
            }
        }
    }
}

@Composable
private fun VideosCountFooter(count: Int) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "${count}件",
            fontSize = 10.sp,
            lineHeight = 12.sp,
            style = VideoTightTextStyle,
            color = TextSecondary.copy(alpha = 0.72f)
        )
    }
}

@Composable
private fun ShortsSectionDivider() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 0.5.dp,
            color = SurfaceHairline
        )
        Text(
            text = "SHORT",
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            color = VideoRed
        )
        HorizontalDivider(
            modifier = Modifier.weight(1f),
            thickness = 0.5.dp,
            color = SurfaceHairline
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoRow(
    video: VideoItem,
    artistName: String,
    isPaired: Boolean,
    isRegistered: Boolean,
    pairedAudioTitle: String?,
    showArtistName: Boolean,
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
    val metaText = if (showArtistName && artistName.isNotBlank()) {
        "$artistName • ${video.durationText}"
    } else {
        video.durationText
    }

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
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isRegistered) {
            Box(
                modifier = Modifier
                    .width(2.5.dp)
                    .height(32.dp)
                    .clip(AccentStripShape)
                    .background(if (isPaired) SongBlue else VideoRed)
            )
            Spacer(modifier = Modifier.width(5.dp))
        }
        if (showVideoThumbnails) {
            MediaThumbnail(
                uriString = video.uriString,
                isVideo = true,
                size = 58.dp,
                cornerRadius = 6.dp
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = video.title,
                fontSize = 11.5.sp,
                lineHeight = 13.5.sp,
                style = VideoTightTextStyle,
                fontWeight = if (isRegistered) FontWeight.SemiBold else FontWeight.Medium,
                color = VideoRed,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(1.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isPaired) {
                    Text(
                        text = "リンク済",
                        color = SongBlue,
                        fontSize = 8.5.sp,
                        lineHeight = 10.sp,
                        style = VideoTightTextStyle,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(VideoBadgeShape)
                            .background(SongBlue.copy(alpha = 0.18f))
                            .padding(horizontal = 4.dp, vertical = 0.5.dp)
                    )
                }
                Text(
                    text = metaText,
                    fontSize = 9.sp,
                    lineHeight = 10.5.sp,
                    style = VideoTightTextStyle,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (pairedAudioTitle != null) {
                    Text(
                        text = pairedAudioTitle,
                        fontSize = 9.sp,
                        lineHeight = 10.5.sp,
                        style = VideoTightTextStyle,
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
    artistName: String,
    isPaired: Boolean,
    isRegistered: Boolean,
    tileHeight: Dp,
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    onPlay: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val showArtistLine = showArtistName && artistName.isNotBlank()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(tileHeight)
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
            .padding(start = 1.dp, end = 1.dp, top = 1.dp, bottom = 0.5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = if (showVideoThumbnails) Arrangement.SpaceBetween else Arrangement.Center
    ) {
        if (showVideoThumbnails) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                MediaThumbnail(
                    uriString = video.uriString,
                    isVideo = true,
                    size = 64.dp,
                    cornerRadius = 4.dp,
                    modifier = Modifier.fillMaxSize()
                )
                if (isPaired) {
                    Text(
                        text = "リンク済",
                        fontSize = 6.5.sp,
                        lineHeight = 7.5.sp,
                        style = VideoTightTextStyle,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(1.5.dp)
                            .clip(VideoBadgeShape)
                            .background(AccentCyan.copy(alpha = 0.85f))
                            .padding(horizontal = 2.dp, vertical = 0.5.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(0.5.dp))
        }
        Text(
            text = video.title,
            fontSize = 7.5.sp,
            lineHeight = 8.5.sp,
            style = VideoTightTextStyle,
            fontWeight = FontWeight.Medium,
            color = VideoRed,
            maxLines = if (showVideoThumbnails) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 1.dp)
        )
        if (showArtistLine) {
            Text(
                text = artistName,
                fontSize = 6.sp,
                lineHeight = 7.sp,
                style = VideoTightTextStyle,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 1.dp)
            )
        }
    }
}
