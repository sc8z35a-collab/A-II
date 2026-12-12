package com.aii.player.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aii.player.data.model.LibraryTrack
import com.aii.player.data.model.TrackKind
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.components.buildHighlightedText
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextPrimary
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed

private val SearchPillShape = RoundedCornerShape(999.dp)
private val ResultRowShape = RoundedCornerShape(12.dp)
private val TagBadgeShape = RoundedCornerShape(6.dp)

private sealed interface SearchHit {
    val key: String

    data class TrackHit(val track: LibraryTrack, val originalIndex: Int) : SearchHit {
        override val key: String = "t:${track.trackId}"
    }

    data class VideoHit(val video: VideoItem) : SearchHit {
        override val key: String = "v:${video.uriString}"
    }
}

/**
 * Fullscreen pure-black search overlay:
 * - Tapping any blank black area returns immediately to the library list
 * - Empty query: shows ONLY the up-to-10 recent search history entries (each with right-side X delete button)
 * - Non-empty query: shows ONLY matching songs (blue) and videos (red), or "0件" if none match
 */
@Composable
fun SearchOverlayScreen(
    query: String,
    searchHistory: List<String>,
    tracks: List<LibraryTrack>,
    videos: List<VideoItem>,
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    onQueryChange: (String) -> Unit,
    onSubmitQuery: (String) -> Unit,
    onDeleteHistory: (String) -> Unit,
    onSelectTrack: (List<LibraryTrack>, Int) -> Unit,
    onSelectVideo: (VideoItem) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    val searchPillInteraction = remember { MutableInteractionSource() }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val hits = remember(query, tracks, videos) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            emptyList()
        } else {
            val result = ArrayList<SearchHit>()
            val matchedVideoUris = HashSet<String>()

            tracks.forEachIndexed { index, track ->
                val matches = track.title.contains(trimmed, ignoreCase = true) ||
                    track.subtitle.contains(trimmed, ignoreCase = true) ||
                    (track.videoItem?.title?.contains(trimmed, ignoreCase = true) == true)
                if (matches) {
                    result += SearchHit.TrackHit(track, index)
                    track.videoItem?.uriString?.let { matchedVideoUris.add(it) }
                }
            }

            videos.forEach { video ->
                if (video.uriString in matchedVideoUris) return@forEach
                val matches = video.title.contains(trimmed, ignoreCase = true) ||
                    video.displayName.contains(trimmed, ignoreCase = true) ||
                    video.artist.contains(trimmed, ignoreCase = true)
                if (matches) {
                    result += SearchHit.VideoHit(video)
                }
            }
            result
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onBack() })
            }
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        // Slim top search bar on pure black
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "戻る",
                    tint = AccentCyan,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(36.dp)
                    .clip(SearchPillShape)
                    .background(SurfaceDark)
                    .border(0.5.dp, SurfaceHairline, SearchPillShape)
                    .clickable(
                        interactionSource = searchPillInteraction,
                        indication = null
                    ) {}
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = AccentCyan,
                    modifier = Modifier.size(17.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = "検索",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = TextPrimary, fontSize = 13.sp),
                        cursorBrush = SolidColor(AccentCyan),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                if (query.isNotBlank()) onSubmitQuery(query)
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable { onQueryChange("") },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        if (query.isBlank()) {
            // Show ONLY saved search history (up to 10 items); tapping blank black space returns to list
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { onBack() })
                    },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(
                    items = searchHistory,
                    key = { it },
                    contentType = { "history" }
                ) { historyQuery ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateItem()
                            .clip(ResultRowShape)
                            .clickable {
                                onQueryChange(historyQuery)
                                onSubmitQuery(historyQuery)
                            }
                            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.History,
                            contentDescription = null,
                            tint = AccentCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = historyQuery,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { onDeleteHistory(historyQuery) },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "削除",
                                tint = TextSecondary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            }
        } else if (hits.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { onBack() })
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "0件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
            }
        } else {
            // Show ONLY matching songs & videos; tapping blank black space returns to list
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { onBack() })
                    },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                items(
                    items = hits,
                    key = { it.key },
                    contentType = {
                        when (it) {
                            is SearchHit.TrackHit -> "track"
                            is SearchHit.VideoHit -> "video"
                        }
                    }
                ) { hit ->
                    when (hit) {
                        is SearchHit.TrackHit -> {
                            val track = hit.track
                            val isVideoItem = track.kind == TrackKind.VIDEO_LABELED
                            val showThumb = !track.isVideoThumbnail || showVideoThumbnails
                            val titleColor = if (isVideoItem) VideoRed else SongBlue
                            val badge = when (track.kind) {
                                TrackKind.PAIRED -> "リンク済"
                                TrackKind.VIDEO_LABELED -> "動画"
                                TrackKind.AUDIO_ONLY -> "曲"
                            }
                            val badgeColor = if (isVideoItem) VideoRed else SongBlue
                            val metaText = if (showArtistName) track.metaLine else track.durationText

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem()
                                    .clip(ResultRowShape)
                                    .background(SurfaceDark)
                                    .border(0.5.dp, SurfaceHairline, ResultRowShape)
                                    .clickable {
                                        onSubmitQuery(query)
                                        onSelectTrack(tracks, hit.originalIndex)
                                        onBack()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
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
                                    Text(
                                        text = buildHighlightedText(track.title, query, titleColor),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = titleColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = badge,
                                            color = badgeColor,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(TagBadgeShape)
                                                .background(badgeColor.copy(alpha = 0.16f))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                        Text(
                                            text = buildHighlightedText(metaText, query, TextSecondary),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        is SearchHit.VideoHit -> {
                            val video = hit.video
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .animateItem()
                                    .clip(ResultRowShape)
                                    .background(SurfaceDark)
                                    .border(0.5.dp, SurfaceHairline, ResultRowShape)
                                    .clickable {
                                        onSubmitQuery(query)
                                        onSelectVideo(video)
                                        onBack()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (showVideoThumbnails) {
                                    MediaThumbnail(
                                        uriString = video.uriString,
                                        isVideo = true,
                                        size = 46.dp,
                                        cornerRadius = 9.dp
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = buildHighlightedText(video.title, query, VideoRed),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = VideoRed,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "動画",
                                            color = VideoRed,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(TagBadgeShape)
                                                .background(VideoRed.copy(alpha = 0.16f))
                                                .padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                        Text(
                                            text = buildHighlightedText(
                                                if (showArtistName && video.artist.isNotBlank()) {
                                                    "${video.artist} • ${video.durationText}"
                                                } else {
                                                    video.durationText
                                                },
                                                query,
                                                TextSecondary
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
