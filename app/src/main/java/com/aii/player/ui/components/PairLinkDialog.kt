package com.aii.player.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.SmartLinkMatcher
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceVariantDark
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VerifiedTeal
import kotlin.math.abs
import kotlin.math.roundToLong

private enum class LinkPickerTab {
    AUDIO,
    VIDEO
}

private val SheetCardShape = RoundedCornerShape(14.dp)
private val CandidateRowShape = RoundedCornerShape(12.dp)
private val RecommendBadgeShape = RoundedCornerShape(6.dp)

/**
 * Full-height ModalBottomSheet Link Studio:
 * - Side-by-side visual Audio <-> Video pair preview cards (tap either side to swap/pick)
 * - Smart candidate matching (title + duration proximity) surfacing likely matches first
 * - One-tap duration-delta offset sync + smooth slider + fine stepper buttons
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PairLinkDialog(
    initialAudio: AudioItem? = null,
    initialVideo: VideoItem? = null,
    initialOffsetMs: Long = 0L,
    allAudios: List<AudioItem>,
    allVideos: List<VideoItem>,
    existingPairAudioUri: String? = null,
    onConfirm: (audioUri: String, videoUri: String, offsetMs: Long) -> Unit,
    onUnlink: ((audioUri: String) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedAudioUri by remember { mutableStateOf(initialAudio?.uriString) }
    var selectedVideoUri by remember { mutableStateOf(initialVideo?.uriString) }
    var offsetMs by remember { mutableLongStateOf(initialOffsetMs) }
    var filterText by remember { mutableStateOf("") }
    var activePicker by remember {
        mutableStateOf(
            when {
                initialAudio != null && initialVideo == null -> LinkPickerTab.VIDEO
                initialVideo != null && initialAudio == null -> LinkPickerTab.AUDIO
                else -> LinkPickerTab.VIDEO
            }
        )
    }

    val selectedAudio = remember(selectedAudioUri, allAudios) {
        allAudios.firstOrNull { it.uriString == selectedAudioUri }
    }
    val selectedVideo = remember(selectedVideoUri, allVideos) {
        allVideos.firstOrNull { it.uriString == selectedVideoUri }
    }

    val bothSelected = selectedAudio != null && selectedVideo != null
    val durationDeltaMs = remember(selectedAudio, selectedVideo) {
        if (selectedAudio != null && selectedVideo != null) {
            selectedVideo.durationMs - selectedAudio.durationMs
        } else {
            0L
        }
    }

    val rankedVideos = remember(selectedAudio, allVideos, filterText) {
        if (selectedAudio != null) {
            SmartLinkMatcher.rankVideosForAudio(selectedAudio, allVideos, filterText)
        } else {
            allVideos
                .filter {
                    filterText.isBlank() ||
                        it.title.contains(filterText, ignoreCase = true) ||
                        it.displayName.contains(filterText, ignoreCase = true)
                }
                .map { com.aii.player.data.model.LinkCandidate(it, 0, false, 0L) }
        }
    }

    val rankedAudios = remember(selectedVideo, allAudios, filterText) {
        if (selectedVideo != null) {
            SmartLinkMatcher.rankAudiosForVideo(selectedVideo, allAudios, filterText)
        } else {
            allAudios
                .filter {
                    filterText.isBlank() ||
                        it.title.contains(filterText, ignoreCase = true) ||
                        it.artist.contains(filterText, ignoreCase = true)
                }
                .map { com.aii.player.data.model.LinkCandidate(it, 0, false, 0L) }
        }
    }

    val linkIconScale by animateFloatAsState(
        targetValue = if (bothSelected) 1.12f else 0.92f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "linkIconScale"
    )
    val linkIconColor by animateColorAsState(
        targetValue = if (bothSelected) VerifiedTeal else TextSecondary,
        animationSpec = tween(220),
        label = "linkIconColor"
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BgDark,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(SurfaceVariantDark)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.90f)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "リンク",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "閉じる")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Side-by-side visual pair cards: [ Audio ] <-> [ Video ]
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PairSlotCard(
                    label = "曲",
                    title = selectedAudio?.title,
                    duration = selectedAudio?.durationText,
                    uriString = selectedAudio?.uriString,
                    albumId = selectedAudio?.albumId,
                    isVideo = false,
                    isActivePicker = activePicker == LinkPickerTab.AUDIO,
                    accent = AccentCyan,
                    onClick = {
                        activePicker = LinkPickerTab.AUDIO
                        filterText = ""
                    },
                    modifier = Modifier.weight(1f)
                )

                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .graphicsLayer {
                            scaleX = linkIconScale
                            scaleY = linkIconScale
                        }
                        .clip(CircleShape)
                        .background(linkIconColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SwapHoriz,
                        contentDescription = null,
                        tint = linkIconColor,
                        modifier = Modifier.size(20.dp)
                    )
                }

                PairSlotCard(
                    label = "動画",
                    title = selectedVideo?.title,
                    duration = selectedVideo?.durationText,
                    uriString = selectedVideo?.uriString,
                    albumId = null,
                    isVideo = true,
                    isActivePicker = activePicker == LinkPickerTab.VIDEO,
                    accent = AccentRose,
                    onClick = {
                        activePicker = LinkPickerTab.VIDEO
                        filterText = ""
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            // Offset controls appear smoothly once both Audio & Video are picked
            AnimatedVisibility(
                visible = bothSelected,
                enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMedium)) + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Surface(
                    color = SurfaceDark,
                    shape = SheetCardShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "オフセット  ${formatOffsetMs(offsetMs)}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = AccentCyan
                            )
                            if (abs(durationDeltaMs) in 200L..30_000L) {
                                Surface(
                                    color = AccentCyan.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { offsetMs = durationDeltaMs }
                                ) {
                                    Text(
                                        text = "尺差 ${formatOffsetMs(durationDeltaMs)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AccentCyan,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        Slider(
                            value = offsetMs.toFloat().coerceIn(-15_000f, 15_000f),
                            onValueChange = { raw ->
                                // Snap to 100ms increments for crisp control
                                offsetMs = ((raw / 100f).roundToLong()) * 100L
                            },
                            valueRange = -15_000f..15_000f,
                            colors = SliderDefaults.colors(
                                thumbColor = AccentCyan,
                                activeTrackColor = AccentCyan,
                                inactiveTrackColor = SurfaceVariantDark
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { offsetMs -= 1000L },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("-1s", style = MaterialTheme.typography.labelSmall) }
                            FilledTonalButton(
                                onClick = { offsetMs -= 100L },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("-0.1s", style = MaterialTheme.typography.labelSmall) }
                            FilledTonalButton(
                                onClick = { offsetMs = 0L },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("0", style = MaterialTheme.typography.labelSmall) }
                            FilledTonalButton(
                                onClick = { offsetMs += 100L },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("+0.1s", style = MaterialTheme.typography.labelSmall) }
                            FilledTonalButton(
                                onClick = { offsetMs += 1000L },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.weight(1f)
                            ) { Text("+1s", style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Search bar for active side
            OutlinedTextField(
                value = filterText,
                onValueChange = { filterText = it },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = if (filterText.isNotEmpty()) {
                    {
                        IconButton(onClick = { filterText = "" }) {
                            Icon(Icons.Rounded.Close, contentDescription = null)
                        }
                    }
                } else {
                    null
                },
                placeholder = {
                    Text(if (activePicker == LinkPickerTab.VIDEO) "動画を検索" else "曲を検索")
                },
                singleLine = true,
                shape = SheetCardShape,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(8.dp))

            // Smart-ranked candidate list
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(bottom = 8.dp)
            ) {
                if (activePicker == LinkPickerTab.VIDEO) {
                    items(
                        items = rankedVideos,
                        key = { it.item.uriString },
                        contentType = { "video_cand" }
                    ) { cand ->
                        val video = cand.item
                        CandidateRow(
                            title = video.title,
                            durationText = video.durationText,
                            uriString = video.uriString,
                            albumId = null,
                            isVideo = true,
                            isSelected = video.uriString == selectedVideoUri,
                            isRecommended = cand.isRecommended,
                            deltaMs = if (selectedAudio != null) cand.durationDeltaMs else null,
                            onClick = { selectedVideoUri = video.uriString },
                            modifier = Modifier.animateItem()
                        )
                    }
                } else {
                    items(
                        items = rankedAudios,
                        key = { it.item.uriString },
                        contentType = { "audio_cand" }
                    ) { cand ->
                        val audio = cand.item
                        CandidateRow(
                            title = audio.title,
                            durationText = audio.durationText,
                            uriString = audio.uriString,
                            albumId = audio.albumId,
                            isVideo = false,
                            isSelected = audio.uriString == selectedAudioUri,
                            isRecommended = cand.isRecommended,
                            deltaMs = if (selectedVideo != null) cand.durationDeltaMs else null,
                            onClick = { selectedAudioUri = audio.uriString },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }

            // Bottom action bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (existingPairAudioUri != null && onUnlink != null) {
                    OutlinedButton(
                        onClick = {
                            onUnlink(existingPairAudioUri)
                            onDismiss()
                        },
                        modifier = Modifier.weight(0.4f)
                    ) {
                        Icon(Icons.Rounded.LinkOff, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("解除")
                    }
                }

                Button(
                    enabled = bothSelected,
                    onClick = {
                        val aUri = selectedAudioUri
                        val vUri = selectedVideoUri
                        if (aUri != null && vUri != null) {
                            onConfirm(aUri, vUri, offsetMs)
                            onDismiss()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentCyan,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.weight(0.6f)
                ) {
                    Text("保存", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun PairSlotCard(
    label: String,
    title: String?,
    duration: String?,
    uriString: String?,
    albumId: Long?,
    isVideo: Boolean,
    isActivePicker: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor by animateColorAsState(
        targetValue = if (isActivePicker) accent else SurfaceVariantDark,
        animationSpec = tween(180),
        label = "slotBorder"
    )
    Surface(
        modifier = modifier
            .clip(SheetCardShape)
            .clickable(onClick = onClick),
        shape = SheetCardShape,
        color = if (isActivePicker) accent.copy(alpha = 0.10f) else SurfaceDark,
        border = BorderStroke(1.5.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (uriString != null) {
                MediaThumbnail(
                    uriString = uriString,
                    albumId = albumId,
                    isVideo = isVideo,
                    size = 42.dp,
                    cornerRadius = 8.dp
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(SurfaceVariantDark),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isVideo) Icons.Rounded.Movie else Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = title ?: "選択",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = if (title != null) Color.White else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (duration != null) {
                    Text(
                        text = duration,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun CandidateRow(
    title: String,
    durationText: String,
    uriString: String,
    albumId: Long?,
    isVideo: Boolean,
    isSelected: Boolean,
    isRecommended: Boolean,
    deltaMs: Long?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (isVideo) AccentRose else AccentCyan
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) accent.copy(alpha = 0.16f) else SurfaceDark,
        animationSpec = tween(140),
        label = "candBg"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CandidateRowShape)
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MediaThumbnail(
            uriString = uriString,
            albumId = albumId,
            isVideo = isVideo,
            size = 46.dp,
            cornerRadius = 8.dp
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (isRecommended) {
                    Row(
                        modifier = Modifier
                            .clip(RecommendBadgeShape)
                            .background(VerifiedTeal.copy(alpha = 0.18f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = VerifiedTeal,
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = "候補",
                            style = MaterialTheme.typography.labelSmall,
                            color = VerifiedTeal,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Text(
                    text = durationText,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
                if (deltaMs != null && abs(deltaMs) >= 1000L) {
                    val sign = if (deltaMs > 0) "+" else "-"
                    Text(
                        text = "(${sign}${abs(deltaMs) / 1000L}s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = AccentCyan
                    )
                }
            }
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = accent
            )
        }
    }
}

fun formatOffsetMs(offsetMs: Long): String {
    val sign = if (offsetMs > 0L) "+" else if (offsetMs < 0L) "-" else ""
    val absMs = abs(offsetMs)
    val sec = absMs / 1000L
    val rem = absMs % 1000L
    return "${sign}${sec}.${String.format("%03d", rem)}s"
}
