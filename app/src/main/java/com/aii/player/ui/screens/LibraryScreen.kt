package com.aii.player.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.TrackKind
import com.aii.player.ui.LibraryFilter
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.components.formatDurationMs
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceVariantDark
import com.aii.player.ui.theme.TextSecondary

@Composable
fun LibraryScreen(
    tracks: List<LibraryTrack>,
    currentTrackId: String?,
    filter: LibraryFilter,
    searchQuery: String,
    isScanning: Boolean,
    hasPermission: Boolean,
    onFilterChange: (LibraryFilter) -> Unit,
    onSearchChange: (String) -> Unit,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onTrackClick: (List<LibraryTrack>, Int) -> Unit,
    onLinkClick: (LibraryTrack) -> Unit,
    modifier: Modifier = Modifier
) {
    val filteredTracks = remember(tracks, filter, searchQuery) {
        tracks.filter { track ->
            val matchesFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.PAIRED -> track.kind == TrackKind.PAIRED
                LibraryFilter.AUDIO_ONLY -> track.kind == TrackKind.AUDIO_ONLY
                LibraryFilter.VIDEO_LABELED -> track.kind == TrackKind.VIDEO_LABELED
            }
            val matchesQuery = searchQuery.isBlank() ||
                track.title.contains(searchQuery, ignoreCase = true) ||
                track.subtitle.contains(searchQuery, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "曲",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = onRefresh) {
                Icon(Icons.Rounded.Refresh, contentDescription = "更新")
            }
        }

        if (isScanning) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = onSearchChange,
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            placeholder = { Text("検索") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )

        Spacer(modifier = Modifier.height(8.dp))

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                FilterChip(
                    selected = filter == LibraryFilter.ALL,
                    onClick = { onFilterChange(LibraryFilter.ALL) },
                    label = { Text("すべて") }
                )
            }
            item {
                FilterChip(
                    selected = filter == LibraryFilter.PAIRED,
                    onClick = { onFilterChange(LibraryFilter.PAIRED) },
                    label = { Text("曲+動画") }
                )
            }
            item {
                FilterChip(
                    selected = filter == LibraryFilter.AUDIO_ONLY,
                    onClick = { onFilterChange(LibraryFilter.AUDIO_ONLY) },
                    label = { Text("音楽") }
                )
            }
            item {
                FilterChip(
                    selected = filter == LibraryFilter.VIDEO_LABELED,
                    onClick = { onFilterChange(LibraryFilter.VIDEO_LABELED) },
                    label = { Text("動画") }
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (!hasPermission) {
            EmptyStateBox(
                title = "権限が必要です",
                actionLabel = "許可",
                onAction = onRequestPermission
            )
        } else if (filteredTracks.isEmpty()) {
            EmptyStateBox(
                title = "曲がありません",
                actionLabel = "更新",
                onAction = onRefresh
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(
                    items = filteredTracks,
                    key = { _, item -> item.trackId }
                ) { index, track ->
                    val isCurrent = track.trackId == currentTrackId
                    LibraryTrackRow(
                        track = track,
                        isCurrent = isCurrent,
                        onClick = { onTrackClick(filteredTracks, index) },
                        onLinkClick = { onLinkClick(track) }
                    )
                }
                item { Spacer(modifier = Modifier.height(80.dp)) }
            }
        }
    }
}

@Composable
private fun LibraryTrackRow(
    track: LibraryTrack,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onLinkClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        color = if (isCurrent) AccentCyan.copy(alpha = 0.14f) else SurfaceDark
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MediaThumbnail(
                uriString = track.audioItem?.uriString ?: track.videoItem?.uriString,
                albumId = track.audioItem?.albumId,
                isVideo = track.audioItem == null,
                size = 52.dp,
                cornerRadius = 10.dp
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
                                .size(16.dp)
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
                        TrackKind.PAIRED -> TrackBadge("曲+動画", AccentRose)
                        TrackKind.VIDEO_LABELED -> TrackBadge("動画", AccentRose.copy(alpha = 0.85f))
                        TrackKind.AUDIO_ONLY -> Unit
                    }
                    val metaText = if (track.subtitle.isNotBlank()) {
                        "${track.subtitle} • ${formatDurationMs(track.durationMs)}"
                    } else {
                        formatDurationMs(track.durationMs)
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

            IconButton(onClick = onLinkClick) {
                Icon(
                    imageVector = if (track.isPaired) Icons.Rounded.Movie else Icons.Rounded.Link,
                    contentDescription = "リンク",
                    tint = if (track.isPaired) AccentRose else TextSecondary
                )
            }
        }
    }
}

@Composable
private fun TrackBadge(label: String, tint: Color) {
    Surface(
        color = tint.copy(alpha = 0.20f),
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
        )
    }
}

@Composable
fun EmptyStateBox(
    title: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(28.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = SurfaceVariantDark,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(14.dp))
                Button(onClick = onAction) {
                    Text(actionLabel)
                }
            }
        }
    }
}
