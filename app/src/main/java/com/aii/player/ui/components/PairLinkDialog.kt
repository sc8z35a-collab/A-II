package com.aii.player.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.LinkCandidate
import com.aii.player.data.model.SmartLinkMatcher
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.theme.AccentBlue
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextPrimary
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VerifiedGreen
import com.aii.player.ui.theme.VideoRed
import kotlin.math.abs

private enum class LinkPickerTab {
    AUDIO,
    VIDEO
}

private val CompactSlotShape = RoundedCornerShape(10.dp)
private val CompactChipShape = RoundedCornerShape(999.dp)
private val CompactRowShape = RoundedCornerShape(10.dp)
private val SheetTopShape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
private val SmallDialogShape = RoundedCornerShape(16.dp)
private val SmallBadgeShape = RoundedCornerShape(4.dp)

private const val MIN_PAIR_OFFSET_MS = -60_000L
private const val MAX_PAIR_OFFSET_MS = 60_000L

private fun formatOffsetSec(offsetMs: Long): String {
    if (offsetMs == 0L) return "±0.0s"
    val sign = if (offsetMs > 0L) "+" else "-"
    val absMs = abs(offsetMs)
    val sec = absMs / 1000L
    val tenths = (absMs % 1000L) / 100L
    return "$sign$sec.${tenths}s"
}

/**
 * Centered popup shown on long-pressing an already linked song or video:
 * allows quick sync offset fine-tuning (calling updatePairOffset live), opening full edit,
 * favorite toggle, or unlinking.
 */
@Composable
fun UnlinkConfirmDialog(
    title: String,
    isVideoSource: Boolean,
    isFavorite: Boolean,
    currentOffsetMs: Long,
    onToggleFavorite: () -> Unit,
    onUpdateOffset: (Long) -> Unit,
    onEditPair: () -> Unit,
    onUnlink: () -> Unit,
    onDismiss: () -> Unit
) {
    var offsetMs by remember(currentOffsetMs) { mutableLongStateOf(currentOffsetMs) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = SmallDialogShape,
            color = BgDark,
            border = BorderStroke(0.75.dp, SurfaceHairline),
            modifier = Modifier.widthIn(min = 248.dp, max = 300.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isVideoSource) VideoRed else SongBlue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onToggleFavorite,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "お気に入り",
                            tint = if (isFavorite) VideoRed else TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OffsetAdjustStrip(
                    offsetMs = offsetMs,
                    onOffsetChange = { next ->
                        offsetMs = next
                        onUpdateOffset(next)
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onEditPair,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentBlue.copy(alpha = 0.20f),
                            contentColor = AccentBlue
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = null,
                            tint = AccentBlue,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "編集",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = AccentBlue
                        )
                    }
                    Button(
                        onClick = onUnlink,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VideoRed.copy(alpha = 0.20f),
                            contentColor = VideoRed
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.LinkOff,
                            contentDescription = null,
                            tint = VideoRed,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "解除",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = VideoRed
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact OLED-black Audio <-> Video link sheet overlay:
 * - Direct tap-to-search slots for Song and Video
 * - Displays SmartLinkMatcher recommendation badge ("一致候補") and duration delta (±X.Xs)
 * - Allows setting real videoOffsetMs (video start offset relative to audio) and customTitle
 */
@Composable
fun PairLinkDialog(
    initialAudio: AudioItem? = null,
    initialVideo: VideoItem? = null,
    initialOffsetMs: Long = 0L,
    initialCustomTitle: String? = null,
    allAudios: List<AudioItem>,
    allVideos: List<VideoItem>,
    showArtistName: Boolean = true,
    showVideoThumbnails: Boolean = true,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    isVideoLabeledAsSong: Boolean = false,
    onToggleVideoSongLabel: ((videoUri: String, labeled: Boolean) -> Unit)? = null,
    onConfirm: (audioUri: String, videoUri: String, videoOffsetMs: Long, customTitle: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedAudioUri by remember(initialAudio?.uriString) { mutableStateOf(initialAudio?.uriString) }
    var selectedVideoUri by remember(initialVideo?.uriString) { mutableStateOf(initialVideo?.uriString) }
    var videoOffsetMs by remember(initialAudio?.uriString, initialVideo?.uriString, initialOffsetMs) {
        mutableLongStateOf(initialOffsetMs)
    }
    var customTitle by remember(initialAudio?.uriString, initialVideo?.uriString, initialCustomTitle) {
        mutableStateOf(initialCustomTitle.orEmpty())
    }
    var filterText by remember { mutableStateOf("") }
    var activePicker by remember(initialAudio?.uriString, initialVideo?.uriString) {
        mutableStateOf(
            when {
                initialAudio != null && initialVideo == null -> LinkPickerTab.VIDEO
                initialVideo != null && initialAudio == null -> LinkPickerTab.AUDIO
                else -> LinkPickerTab.VIDEO
            }
        )
    }
    var searchingSlot by remember { mutableStateOf<LinkPickerTab?>(null) }

    BackHandler(enabled = true) {
        when {
            searchingSlot != null -> {
                filterText = ""
                searchingSlot = null
            }
            selectedAudioUri != null && (initialAudio == null || selectedAudioUri != initialAudio.uriString) -> {
                selectedAudioUri = null
                activePicker = LinkPickerTab.AUDIO
            }
            selectedVideoUri != null && (initialVideo == null || selectedVideoUri != initialVideo.uriString) -> {
                selectedVideoUri = null
                activePicker = LinkPickerTab.VIDEO
            }
            selectedAudioUri != null && selectedVideoUri == null && activePicker == LinkPickerTab.AUDIO -> {
                selectedAudioUri = null
            }
            else -> onDismiss()
        }
    }

    val selectedAudio = remember(selectedAudioUri, allAudios) {
        allAudios.firstOrNull { it.uriString == selectedAudioUri }
    }
    val selectedVideo = remember(selectedVideoUri, allVideos) {
        allVideos.firstOrNull { it.uriString == selectedVideoUri }
    }

    val bothSelected = selectedAudio != null && selectedVideo != null

    val rankedVideos = remember(selectedAudio, allVideos, filterText) {
        if (selectedAudio != null) {
            SmartLinkMatcher.rankVideosForAudio(selectedAudio, allVideos, filterText)
        } else {
            allVideos
                .filter {
                    filterText.isBlank() ||
                        it.title.contains(filterText, ignoreCase = true) ||
                        it.displayName.contains(filterText, ignoreCase = true) ||
                        it.artist.contains(filterText, ignoreCase = true)
                }
                .map { LinkCandidate(it, 0, false, 0L) }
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
                .map { LinkCandidate(it, 0, false, 0L) }
        }
    }

    val linkIconScale by animateFloatAsState(
        targetValue = if (bothSelected) 1.08f else 0.92f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium),
        label = "linkIconScale"
    )
    val linkIconColor by animateColorAsState(
        targetValue = if (bothSelected) VerifiedGreen else TextSecondary,
        animationSpec = tween(180),
        label = "linkIconColor"
    )

    val scrimInteraction = remember { MutableInteractionSource() }
    val sheetInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.72f))
            .clickable(interactionSource = scrimInteraction, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(if (bothSelected) 0.68f else 0.56f)
                .clip(SheetTopShape)
                .background(BgDark)
                .border(0.75.dp, SurfaceHairline, SheetTopShape)
                .clickable(interactionSource = sheetInteraction, indication = null) {}
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 7.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(32.dp)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(SurfaceHairline)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                InlineSearchableSlotPill(
                    title = selectedAudio?.title,
                    uriString = selectedAudio?.uriString,
                    isVideo = false,
                    showThumb = true,
                    isActivePicker = activePicker == LinkPickerTab.AUDIO,
                    isInlineSearching = searchingSlot == LinkPickerTab.AUDIO,
                    query = if (searchingSlot == LinkPickerTab.AUDIO) filterText else "",
                    onQueryChange = { filterText = it },
                    onClearSearch = {
                        filterText = ""
                        searchingSlot = null
                    },
                    accent = SongBlue,
                    onClick = {
                        if (activePicker != LinkPickerTab.AUDIO) {
                            filterText = ""
                        }
                        activePicker = LinkPickerTab.AUDIO
                        searchingSlot = LinkPickerTab.AUDIO
                    },
                    modifier = Modifier.weight(1f)
                )

                Box(
                    modifier = Modifier
                        .size(24.dp)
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
                        modifier = Modifier.size(14.dp)
                    )
                }

                InlineSearchableSlotPill(
                    title = selectedVideo?.title,
                    uriString = selectedVideo?.uriString,
                    isVideo = true,
                    showThumb = showVideoThumbnails,
                    isActivePicker = activePicker == LinkPickerTab.VIDEO,
                    isInlineSearching = searchingSlot == LinkPickerTab.VIDEO,
                    query = if (searchingSlot == LinkPickerTab.VIDEO) filterText else "",
                    onQueryChange = { filterText = it },
                    onClearSearch = {
                        filterText = ""
                        searchingSlot = null
                    },
                    accent = VideoRed,
                    onClick = {
                        if (activePicker != LinkPickerTab.VIDEO) {
                            filterText = ""
                        }
                        activePicker = LinkPickerTab.VIDEO
                        searchingSlot = LinkPickerTab.VIDEO
                    },
                    modifier = Modifier.weight(1f)
                )

                if (onToggleFavorite != null) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .border(0.5.dp, SurfaceHairline, CircleShape)
                            .clickable(onClick = onToggleFavorite),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "お気に入り",
                            tint = if (isFavorite) VideoRed else TextSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(7.dp))

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                contentPadding = PaddingValues(bottom = 4.dp)
            ) {
                if (activePicker == LinkPickerTab.VIDEO) {
                    items(
                        items = rankedVideos,
                        key = { it.item.uriString },
                        contentType = { "video_cand" }
                    ) { cand ->
                        val video = cand.item
                        val meta = if (showArtistName && video.artist.isNotBlank()) {
                            "${video.artist} • ${video.durationText}"
                        } else {
                            video.durationText
                        }
                        CompactCandidateRow(
                            title = video.title,
                            subtitle = meta,
                            highlightQuery = filterText,
                            uriString = video.uriString,
                            isVideo = true,
                            showThumb = showVideoThumbnails,
                            isSelected = video.uriString == selectedVideoUri,
                            isRecommended = cand.isRecommended,
                            durationDeltaText = if (selectedAudio != null) formatOffsetSec(cand.durationDeltaMs) else null,
                            onClick = {
                                selectedVideoUri = video.uriString
                                filterText = ""
                                searchingSlot = null
                            },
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
                        val meta = if (showArtistName && audio.artist.isNotBlank()) {
                            "${audio.artist} • ${audio.durationText}"
                        } else {
                            audio.durationText
                        }
                        CompactCandidateRow(
                            title = audio.title,
                            subtitle = meta,
                            highlightQuery = filterText,
                            uriString = audio.uriString,
                            isVideo = false,
                            showThumb = true,
                            isSelected = audio.uriString == selectedAudioUri,
                            isRecommended = cand.isRecommended,
                            durationDeltaText = if (selectedVideo != null) formatOffsetSec(cand.durationDeltaMs) else null,
                            onClick = {
                                selectedAudioUri = audio.uriString
                                filterText = ""
                                searchingSlot = null
                            },
                            modifier = Modifier.animateItem()
                        )
                    }
                }
            }

            // Real video offset + optional custom title controls when both sides are chosen
            if (bothSelected) {
                Spacer(modifier = Modifier.height(6.dp))
                OffsetAdjustStrip(
                    offsetMs = videoOffsetMs,
                    onOffsetChange = { videoOffsetMs = it }
                )
                Spacer(modifier = Modifier.height(5.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(34.dp)
                        .clip(CompactSlotShape)
                        .background(SurfaceDark)
                        .border(0.5.dp, SurfaceHairline, CompactSlotShape)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (customTitle.isEmpty()) {
                            Text(
                                text = "カスタム表示名 (任意)",
                                fontSize = 11.sp,
                                color = TextSecondary,
                                maxLines = 1
                            )
                        }
                        BasicTextField(
                            value = customTitle,
                            onValueChange = { customTitle = it },
                            singleLine = true,
                            textStyle = TextStyle(color = TextPrimary, fontSize = 12.sp),
                            cursorBrush = SolidColor(AccentBlue),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (customTitle.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                                .clickable { customTitle = "" },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "クリア",
                                tint = TextSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (initialVideo != null && onToggleVideoSongLabel != null) {
                    Surface(
                        color = if (isVideoLabeledAsSong) AccentBlue.copy(alpha = 0.20f) else SurfaceDark,
                        shape = CompactChipShape,
                        border = BorderStroke(0.5.dp, if (isVideoLabeledAsSong) AccentBlue else SurfaceHairline),
                        modifier = Modifier
                            .height(36.dp)
                            .clip(CompactChipShape)
                            .clickable {
                                onToggleVideoSongLabel(initialVideo.uriString, !isVideoLabeledAsSong)
                                onDismiss()
                            }
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isVideoLabeledAsSong) "曲解除" else "曲に追加",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isVideoLabeledAsSong) SongBlue else TextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                Button(
                    enabled = bothSelected,
                    onClick = {
                        val aUri = selectedAudioUri
                        val vUri = selectedVideoUri
                        if (aUri != null && vUri != null) {
                            onConfirm(
                                aUri,
                                vUri,
                                videoOffsetMs,
                                customTitle.trim().takeIf { it.isNotEmpty() }
                            )
                            onDismiss()
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AccentBlue,
                        contentColor = Color.White,
                        disabledContainerColor = SurfaceHairline,
                        disabledContentColor = TextSecondary
                    ),
                    contentPadding = PaddingValues(vertical = 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                ) {
                    Text(
                        text = "保存",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun OffsetAdjustStrip(
    offsetMs: Long,
    onOffsetChange: (Long) -> Unit
) {
    fun nudge(deltaMs: Long) {
        onOffsetChange((offsetMs + deltaMs).coerceIn(MIN_PAIR_OFFSET_MS, MAX_PAIR_OFFSET_MS))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CompactSlotShape)
            .background(SurfaceDark)
            .border(0.5.dp, SurfaceHairline, CompactSlotShape)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = "映像オフセット",
            fontSize = 10.sp,
            color = TextSecondary
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            OffsetStepChip("-1s") { nudge(-1_000L) }
            OffsetStepChip("-0.1s") { nudge(-100L) }
            Text(
                text = formatOffsetSec(offsetMs),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (offsetMs == 0L) TextPrimary else VerifiedGreen,
                modifier = Modifier
                    .clip(SmallBadgeShape)
                    .clickable { onOffsetChange(0L) }
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            )
            OffsetStepChip("+0.1s") { nudge(100L) }
            OffsetStepChip("+1s") { nudge(1_000L) }
        }
    }
}

@Composable
private fun OffsetStepChip(
    label: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(SmallBadgeShape)
            .background(AccentBlue.copy(alpha = 0.14f))
            .border(0.5.dp, AccentBlue.copy(alpha = 0.5f), SmallBadgeShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = AccentBlue
        )
    }
}

@Composable
private fun InlineSearchableSlotPill(
    title: String?,
    uriString: String?,
    isVideo: Boolean,
    showThumb: Boolean,
    isActivePicker: Boolean,
    isInlineSearching: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(isInlineSearching) {
        if (isInlineSearching) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    val borderColor by animateColorAsState(
        targetValue = if (isInlineSearching || isActivePicker) accent else SurfaceHairline,
        animationSpec = tween(160),
        label = "slotBorder"
    )
    Surface(
        modifier = modifier
            .height(40.dp)
            .clip(CompactSlotShape)
            .clickable(onClick = onClick),
        shape = CompactSlotShape,
        color = if (isInlineSearching || isActivePicker) accent.copy(alpha = 0.14f) else SurfaceDark,
        border = BorderStroke(if (isInlineSearching) 1.dp else 0.75.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isInlineSearching) {
                Icon(
                    imageVector = if (isVideo) Icons.Rounded.Movie else Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (query.isEmpty()) {
                        Text(
                            text = if (isVideo) "動画" else "曲",
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        singleLine = true,
                        textStyle = TextStyle(color = TextPrimary, fontSize = 12.sp),
                        cursorBrush = SolidColor(accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                    )
                }
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onClearSearch),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = TextSecondary,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            } else {
                if (uriString != null && showThumb) {
                    MediaThumbnail(
                        uriString = uriString,
                        isVideo = isVideo,
                        size = 26.dp,
                        cornerRadius = 5.dp
                    )
                } else {
                    Icon(
                        imageVector = if (isVideo) Icons.Rounded.Movie else Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(15.dp)
                    )
                }
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = title ?: if (isVideo) "動画" else "曲",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (title != null) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (title != null) accent else TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun CompactCandidateRow(
    title: String,
    subtitle: String,
    highlightQuery: String,
    uriString: String,
    isVideo: Boolean,
    showThumb: Boolean,
    isSelected: Boolean,
    isRecommended: Boolean,
    durationDeltaText: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (isVideo) VideoRed else SongBlue
    val bgColor by animateColorAsState(
        targetValue = if (isSelected) accent.copy(alpha = 0.16f) else SurfaceDark,
        animationSpec = tween(130),
        label = "candBg"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CompactRowShape)
            .background(bgColor)
            .border(0.5.dp, if (isSelected) accent.copy(alpha = 0.5f) else SurfaceHairline, CompactRowShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showThumb) {
            MediaThumbnail(
                uriString = uriString,
                isVideo = isVideo,
                size = 32.dp,
                cornerRadius = 6.dp
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = buildHighlightedText(title, highlightQuery, accent),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isRecommended) {
                    Text(
                        text = "一致候補",
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = VerifiedGreen,
                        modifier = Modifier
                            .clip(SmallBadgeShape)
                            .background(VerifiedGreen.copy(alpha = 0.16f))
                            .padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = buildHighlightedText(subtitle, highlightQuery, TextSecondary),
                    fontSize = 10.sp,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (durationDeltaText != null) {
                    Text(
                        text = "尺差 $durationDeltaText",
                        fontSize = 9.5.sp,
                        color = if (isRecommended) VerifiedGreen else TextSecondary,
                        maxLines = 1
                    )
                }
            }
        }
        if (isSelected) {
            Icon(
                imageVector = Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
