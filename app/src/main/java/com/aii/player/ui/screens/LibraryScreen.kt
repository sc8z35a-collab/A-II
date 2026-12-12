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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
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
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.TrackKind
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceVariantDark
import com.aii.player.ui.theme.TextSecondary

private val RowShape = RoundedCornerShape(14.dp)
private val BadgeShape = RoundedCornerShape(6.dp)
private val ActiveRowColor = AccentCyan.copy(alpha = 0.16f)
private val PairedBadgeBg = AccentRose.copy(alpha = 0.20f)
private val VideoBadgeBg = AccentRose.copy(alpha = 0.16f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    tracks: List<LibraryTrack>,
    currentTrackId: String?,
    isScanning: Boolean,
    hasPermission: Boolean,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    nestedScrollConnection: NestedScrollConnection,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onTrackClick: (List<LibraryTrack>, Int) -> Unit,
    onTrackLongPress: (LibraryTrack) -> Unit,
    onLinkClick: (LibraryTrack) -> Unit,
    modifier: Modifier = Modifier
) {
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
        if (tracks.isEmpty()) {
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
                itemsIndexed(
                    items = tracks,
                    key = { _, item -> item.trackId },
                    contentType = { _, item -> item.kind }
                ) { index, track ->
                    val isCurrent = track.trackId == currentTrackId
                    LibraryTrackRow(
                        track = track,
                        isCurrent = isCurrent,
                        onClick = { onTrackClick(tracks, index) },
                        onLongPress = { onTrackLongPress(track) },
                        onLinkClick = { onLinkClick(track) },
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
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onLinkClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val bgColor by animateColorAsState(
        targetValue = if (isCurrent) ActiveRowColor else SurfaceDark,
        animationSpec = tween(durationMillis = 150),
        label = "trackRowBg"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RowShape)
            .background(bgColor)
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                }
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MediaThumbnail(
            uriString = track.thumbnailUri,
            albumId = track.thumbnailAlbumId,
            isVideo = track.isVideoThumbnail,
            size = 48.dp,
            cornerRadius = 10.dp,
            fallbackUriString = if (!track.isVideoThumbnail) track.videoItem?.uriString else null
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (isCurrent) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = AccentCyan,
                        modifier = Modifier
                            .size(15.dp)
                            .padding(end = 4.dp)
                    )
                }
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                    color = if (isCurrent) AccentCyan else MaterialTheme.colorScheme.onSurface,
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
                    TrackKind.PAIRED -> TrackBadge("曲+動画", AccentRose, PairedBadgeBg)
                    TrackKind.VIDEO_LABELED -> TrackBadge("動画", AccentRose, VideoBadgeBg)
                    TrackKind.AUDIO_ONLY -> Unit
                }
                Text(
                    text = track.metaLine,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        IconButton(
            onClick = onLinkClick,
            modifier = Modifier.size(36.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(if (track.isPaired) AccentCyan.copy(alpha = 0.20f) else Color.Transparent),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.SwapHoriz,
                    contentDescription = "リンク",
                    tint = if (track.isPaired) AccentCyan else TextSecondary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
private fun TrackBadge(label: String, tint: Color, background: Color) {
    Text(
        text = label,
        color = tint,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(BadgeShape)
            .background(background)
            .padding(horizontal = 6.dp, vertical = 1.dp)
    )
}
