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
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.aii.player.ui.theme.VideoRed

private val ShufflePillShape = RoundedCornerShape(999.dp)

/**
 * Dedicated Smart Shuffle tab (strictly separate from main library order):
 * - Biases songs/videos unheard for >= 2 days to appear near the top with high probability
 * - Unified 1-tap toggle button switches between Songs (Blue) and Videos (Red) — never mixes them
 * - Supports default 36-item dense grid and list view, with showArtistName on both Songs and Videos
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
    onToggleKind: () -> Unit,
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
            onToggleKind = onToggleKind,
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
            showArtistName = showArtistName,
            showVideoThumbnails = showVideoThumbnails,
            topContentPadding = topContentPadding,
            bottomContentPadding = bottomContentPadding,
            nestedScrollConnection = nestedScrollConnection,
            onRefresh = onReshuffle,
            onRequestPermission = onRequestPermission,
            onPlayVideo = { video -> onPlayVideo(shuffledVideos, video) },
            onLongPressVideo = onLongPressVideo,
            groupShortsBelow = false,
            headerContent = header,
            modifier = modifier.fillMaxSize()
        )
    }
}

@Composable
private fun ShuffleHeaderRow(
    mediaKind: ShuffleMediaKind,
    onToggleKind: () -> Unit,
    onReshuffle: () -> Unit
) {
    val isVideo = mediaKind == ShuffleMediaKind.VIDEOS
    val activeColor by animateColorAsState(
        targetValue = if (isVideo) VideoRed else SongBlue,
        animationSpec = tween(160),
        label = "shuffleModeColor"
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Unified single toggle button for Songs <-> Videos (never mixed)
        Row(
            modifier = Modifier
                .height(30.dp)
                .clip(ShufflePillShape)
                .background(activeColor.copy(alpha = 0.16f))
                .border(0.6.dp, activeColor.copy(alpha = 0.75f), ShufflePillShape)
                .clickable(onClick = onToggleKind)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isVideo) Icons.Rounded.VideoLibrary else Icons.Rounded.LibraryMusic,
                contentDescription = null,
                tint = activeColor,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = if (isVideo) "動画" else "曲",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = activeColor
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.SwapHoriz,
                contentDescription = null,
                tint = activeColor.copy(alpha = 0.8f),
                modifier = Modifier.size(13.dp)
            )
        }

        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(BgDark)
                .border(0.5.dp, SurfaceHairline, CircleShape)
                .clickable(onClick = onReshuffle),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Shuffle,
                contentDescription = "シャッフル",
                tint = if (isVideo) VideoRed else AccentCyan,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
