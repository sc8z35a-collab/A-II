package com.aii.player.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.ShuffleMediaKind
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed

private val ShufflePillShape = RoundedCornerShape(999.dp)

/**
 * Dedicated Smart Shuffle tab (strictly separate from the main library order):
 * - Biases songs/videos unheard for >= 2 days to appear near the top with high probability
 * - Strictly separates Songs (Blue) and Videos (Red) — never mixes them together
 * - Supports both standard list and 24-item dense grid mode
 */
@Composable
fun ShuffleScreen(
    mediaKind: ShuffleMediaKind,
    shuffledSongs: List<LibraryTrack>,
    shuffledVideos: List<VideoItem>,
    allAudios: List<AudioItem>,
    labeledVideoUris: Set<String>,
    pairs: List<MediaPair>,
    currentTrackId: String?,
    isScanning: Boolean,
    hasPermission: Boolean,
    isDenseGridMode: Boolean,
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    nestedScrollConnection: NestedScrollConnection,
    onSelectKind: (ShuffleMediaKind) -> Unit,
    onReshuffle: () -> Unit,
    onRequestPermission: () -> Unit,
    onPlaySong: (List<LibraryTrack>, Int) -> Unit,
    onLongPressSong: (LibraryTrack) -> Unit,
    onPlayVideo: (List<VideoItem>, VideoItem) -> Unit,
    onLongPressVideo: (VideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    val header: @Composable () -> Unit = {
        ShuffleHeaderRow(
            mediaKind = mediaKind,
            onSelectKind = onSelectKind,
            onReshuffle = onReshuffle
        )
    }

    when (mediaKind) {
        ShuffleMediaKind.SONGS -> LibraryScreen(
            tracks = shuffledSongs,
            currentTrackId = currentTrackId,
            isScanning = isScanning,
            hasPermission = hasPermission,
            isDenseGridMode = isDenseGridMode,
            showArtistName = showArtistName,
            showVideoThumbnails = showVideoThumbnails,
            topContentPadding = topContentPadding,
            bottomContentPadding = bottomContentPadding,
            nestedScrollConnection = nestedScrollConnection,
            onRefresh = onReshuffle,
            onRequestPermission = onRequestPermission,
            onTrackClick = onPlaySong,
            onTrackLongPress = onLongPressSong,
            headerContent = header,
            modifier = modifier.fillMaxSize()
        )

        ShuffleMediaKind.VIDEOS -> VideosScreen(
            videos = shuffledVideos,
            audios = allAudios,
            labeledVideoUris = labeledVideoUris,
            pairs = pairs,
            isScanning = isScanning,
            hasPermission = hasPermission,
            isDenseGridMode = isDenseGridMode,
            showVideoThumbnails = showVideoThumbnails,
            topContentPadding = topContentPadding,
            bottomContentPadding = bottomContentPadding,
            nestedScrollConnection = nestedScrollConnection,
            onRefresh = onReshuffle,
            onRequestPermission = onRequestPermission,
            onPlayVideo = { video -> onPlayVideo(shuffledVideos, video) },
            onLongPressVideo = onLongPressVideo,
            headerContent = header,
            modifier = modifier.fillMaxSize()
        )
    }
}

@Composable
private fun ShuffleHeaderRow(
    mediaKind: ShuffleMediaKind,
    onSelectKind: (ShuffleMediaKind) -> Unit,
    onReshuffle: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ShuffleKindChip(
                label = "曲",
                selected = mediaKind == ShuffleMediaKind.SONGS,
                activeColor = SongBlue,
                onClick = { onSelectKind(ShuffleMediaKind.SONGS) }
            )
            ShuffleKindChip(
                label = "動画",
                selected = mediaKind == ShuffleMediaKind.VIDEOS,
                activeColor = VideoRed,
                onClick = { onSelectKind(ShuffleMediaKind.VIDEOS) }
            )
        }

        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(BgDark)
                .border(0.5.dp, SurfaceHairline, CircleShape)
                .clickable(onClick = onReshuffle),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Shuffle,
                contentDescription = "シャッフル",
                tint = if (mediaKind == ShuffleMediaKind.VIDEOS) VideoRed else AccentCyan,
                modifier = Modifier.size(17.dp)
            )
        }
    }
}

@Composable
private fun ShuffleKindChip(
    label: String,
    selected: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (selected) activeColor.copy(alpha = 0.20f) else BgDark,
        animationSpec = tween(150),
        label = "shuffleChipBg"
    )
    val border by animateColorAsState(
        targetValue = if (selected) activeColor else SurfaceHairline,
        animationSpec = tween(150),
        label = "shuffleChipBorder"
    )
    Box(
        modifier = Modifier
            .height(30.dp)
            .clip(ShufflePillShape)
            .background(bg)
            .border(0.5.dp, border, ShufflePillShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) activeColor else TextSecondary
        )
    }
}
