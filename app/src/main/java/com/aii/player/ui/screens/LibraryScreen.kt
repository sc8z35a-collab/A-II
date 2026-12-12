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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.TrackKind
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed

private val RowShape = RoundedCornerShape(12.dp)
private val GridTileShape = RoundedCornerShape(10.dp)
private val BadgeShape = RoundedCornerShape(5.dp)
private val ActiveRowColor = AccentCyan.copy(alpha = 0.14f)
private val PairedBadgeBg = SongBlue.copy(alpha = 0.18f)
private val VideoBadgeBg = VideoRed.copy(alpha = 0.18f)

/**
 * Pure OLED black Song library view:
 * - No link buttons on rows (long-press opens link or small unlink confirmation)
 * - Song titles in SongBlue, standalone labeled video titles in VideoRed, paired badge = "リンク済"
 * - Supports both standard list and 24-item portrait 4-column dense grid view ("一覧")
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    tracks: List<LibraryTrack>,
    currentTrackId: String?,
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
    onTrackClick: (List<LibraryTrack>, Int) -> Unit,
    onTrackLongPress: (LibraryTrack) -> Unit,
    headerContent: (@Composable () -> Unit)? = null,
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
        if (tracks.isEmpty()) {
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
            // 4 columns x ~6 rows = 24 items visible simultaneously on phone portrait screen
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
                gridItemsIndexed(
                    items = tracks,
                    key = { _, item -> item.trackId },
                    contentType = { _, item -> item.kind }
                ) { index, track ->
                    LibraryTrackGridTile(
                        track = track,
                        isCurrent = track.trackId == currentTrackId,
                        showVideoThumbnails = showVideoThumbnails,
                        onClick = { onTrackClick(tracks, index) },
                        onLongPress = { onTrackLongPress(track) },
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
                itemsIndexed(
                    items = tracks,
                    key = { _, item -> item.trackId },
                    contentType = { _, item -> item.kind }
                ) { index, track ->
                    LibraryTrackRow(
                        track = track,
                        isCurrent = track.trackId == currentTrackId,
                        showArtistName = showArtistName,
                        showVideoThumbnails = showVideoThumbnails,
                        onClick = { onTrackClick(tracks, index) },
                        onLongPress = { onTrackLongPress(track) },
                        modifier = Modifier.animateItem()
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryTrackRow(
    track: LibraryTrack,
    isCurrent: Boolean,
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val isVideoEntry = track.kind == TrackKind.VIDEO_LABELED
    val titleColor = if (isVideoEntry) VideoRed else SongBlue
    val showThumb = !track.isVideoThumbnail || showVideoThumbnails
    val metaText = if (showArtistName) track.metaLine else track.durationText

    val bgColor by animateColorAsState(
        targetValue = if (isCurrent) ActiveRowColor else BgDark,
        animationSpec = tween(durationMillis = 150),
        label = "trackRowBg"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RowShape)
            .background(bgColor)
            .border(0.5.dp, if (isCurrent) AccentCyan.copy(alpha = 0.45f) else SurfaceHairline, RowShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                }
            )
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showThumb) {
            MediaThumbnail(
                uriString = track.thumbnailUri,
                albumId = track.thumbnailAlbumId,
                isVideo = track.isVideoThumbnail,
                size = 46.dp,
                cornerRadius = 9.dp,
                fallbackUriString = if (!track.isVideoThumbnail && showVideoThumbnails) {
                    track.videoItem?.uriString
                } else {
                    null
                }
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCurrent) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = titleColor,
                        modifier = Modifier
                            .size(14.dp)
                            .padding(end = 4.dp)
                    )
                }
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    color = titleColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                when (track.kind) {
                    TrackKind.PAIRED -> TrackBadge("リンク済", SongBlue, PairedBadgeBg)
                    TrackKind.VIDEO_LABELED -> TrackBadge("動画", VideoRed, VideoBadgeBg)
                    TrackKind.AUDIO_ONLY -> Unit
                }
                Text(
                    text = metaText,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryTrackGridTile(
    track: LibraryTrack,
    isCurrent: Boolean,
    showVideoThumbnails: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val isVideoEntry = track.kind == TrackKind.VIDEO_LABELED
    val titleColor = if (isVideoEntry) VideoRed else SongBlue
    val showThumb = !track.isVideoThumbnail || showVideoThumbnails

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(GridTileShape)
            .background(if (isCurrent) ActiveRowColor else BgDark)
            .border(0.5.dp, if (isCurrent) AccentCyan else SurfaceHairline, GridTileShape)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                }
            )
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (showThumb) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(74.dp),
                contentAlignment = Alignment.Center
            ) {
                MediaThumbnail(
                    uriString = track.thumbnailUri,
                    albumId = track.thumbnailAlbumId,
                    isVideo = track.isVideoThumbnail,
                    size = 74.dp,
                    cornerRadius = 7.dp,
                    fallbackUriString = if (!track.isVideoThumbnail && showVideoThumbnails) {
                        track.videoItem?.uriString
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxSize()
                )
                if (track.kind == TrackKind.PAIRED) {
                    Text(
                        text = "リンク済",
                        fontSize = 8.sp,
                        lineHeight = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(2.dp)
                            .clip(BadgeShape)
                            .background(AccentCyan.copy(alpha = 0.85f))
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.height(3.dp))
        }
        Text(
            text = track.title,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
            color = titleColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .height(25.dp)
        )
    }
}

@Composable
private fun TrackBadge(
    label: String,
    textColor: Color,
    backgroundColor: Color
) {
    Text(
        text = label,
        color = textColor,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(BadgeShape)
            .background(backgroundColor)
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
}
