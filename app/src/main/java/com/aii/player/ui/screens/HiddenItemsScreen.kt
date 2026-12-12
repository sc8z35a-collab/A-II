package com.aii.player.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import kotlin.math.hypot
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SongBlue
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextPrimary
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VideoRed
import kotlin.math.abs
import kotlin.math.sign

private enum class HiddenManagerTab {
    HIDDEN_LIST,
    PICK_VIDEOS,
    PICK_SONGS
}

private val HiddenChipShape = RoundedCornerShape(999.dp)
private val HiddenRowShape = RoundedCornerShape(12.dp)
private val HiddenBadgeShape = RoundedCornerShape(5.dp)

/**
 * Pure range-selection helper for long-press + drag-scroll batch selection.
 * Supports forward drag, reverse drag, overshoot retraction, and batch deselection cleanly.
 */
object HiddenRangeSelector {

    fun applyRange(
        baseSelection: Set<String>,
        orderedUris: List<String>,
        startIndex: Int,
        currentIndex: Int,
        select: Boolean
    ): Set<String> {
        if (orderedUris.isEmpty()) return baseSelection
        val clampedStart = startIndex.coerceIn(0, orderedUris.lastIndex)
        val clampedEnd = currentIndex.coerceIn(0, orderedUris.lastIndex)
        val from = minOf(clampedStart, clampedEnd)
        val to = maxOf(clampedStart, clampedEnd)
        val updated = LinkedHashSet<String>(baseSelection)
        for (i in from..to) {
            val uri = orderedUris[i]
            if (select) {
                updated.add(uri)
            } else {
                updated.remove(uri)
            }
        }
        return updated
    }
}

/**
 * Pure OLED black App-Local Hidden Manager:
 * - Tap OR long-press + drag-scroll (with 120FPS edge auto-scroll) to batch range-select videos/songs
 * - View & directly play/watch hidden videos and songs inside the "非表示中" tab
 * - Bulk-select hidden items (via tap or long-press drag range) to unhide ("再表示")
 */
@Composable
fun HiddenItemsScreen(
    visibleAudios: List<AudioItem>,
    visibleVideos: List<VideoItem>,
    hiddenAudios: List<AudioItem>,
    hiddenVideos: List<VideoItem>,
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    onHideItems: (Collection<String>) -> Unit,
    onUnhideItems: (Collection<String>) -> Unit,
    onPlayHiddenVideo: (VideoItem) -> Unit,
    onPlayHiddenSong: (AudioItem) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val totalHiddenCount = hiddenVideos.size + hiddenAudios.size
    var activeTab by remember {
        mutableStateOf(
            if (totalHiddenCount > 0) HiddenManagerTab.HIDDEN_LIST else HiddenManagerTab.PICK_VIDEOS
        )
    }
    var selectedToHide by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedToUnhide by remember { mutableStateOf<Set<String>>(emptySet()) }

    // Automatically prune stale selection keys if items were deleted from device or moved
    val visibleUriSet = remember(visibleAudios, visibleVideos) {
        HashSet<String>(visibleAudios.size + visibleVideos.size).apply {
            visibleVideos.forEach { add(it.uriString) }
            visibleAudios.forEach { add(it.uriString) }
        }
    }
    val hiddenUriSet = remember(hiddenAudios, hiddenVideos) {
        HashSet<String>(hiddenAudios.size + hiddenVideos.size).apply {
            hiddenVideos.forEach { add(it.uriString) }
            hiddenAudios.forEach { add(it.uriString) }
        }
    }
    LaunchedEffect(visibleUriSet) {
        if (selectedToHide.any { it !in visibleUriSet }) {
            selectedToHide = selectedToHide.filterTo(LinkedHashSet()) { it in visibleUriSet }
        }
    }
    LaunchedEffect(hiddenUriSet) {
        if (selectedToUnhide.any { it !in hiddenUriSet }) {
            selectedToUnhide = selectedToUnhide.filterTo(LinkedHashSet()) { it in hiddenUriSet }
        }
    }

    val isInHiddenTab = activeTab == HiddenManagerTab.HIDDEN_LIST
    val activeSelectionCount = if (isInHiddenTab) selectedToUnhide.size else selectedToHide.size

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BgDark)
            .pointerInput(Unit) {}
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Compact header: Back + Title + Clear + Bulk Hide/Unhide action button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "戻る",
                        tint = TextPrimary
                    )
                }
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "非表示",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            }

            if (activeSelectionCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = {
                            if (isInHiddenTab) {
                                selectedToUnhide = emptySet()
                            } else {
                                selectedToHide = emptySet()
                            }
                        },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "選択解除",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Button(
                        onClick = {
                            if (isInHiddenTab) {
                                onUnhideItems(selectedToUnhide)
                                selectedToUnhide = emptySet()
                            } else {
                                onHideItems(selectedToHide)
                                selectedToHide = emptySet()
                            }
                        },
                        shape = HiddenChipShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AccentCyan,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier
                            .padding(end = 4.dp)
                            .height(32.dp)
                    ) {
                        Text(
                            text = if (isInHiddenTab) "再表示 ($activeSelectionCount)" else "非表示 ($activeSelectionCount)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }
            }
        }

        // 3 compact filter chips: [ 非表示中(N) ]  [ 動画 ]  [ 曲 ]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HiddenFilterChip(
                label = "非表示中 ($totalHiddenCount)",
                selected = activeTab == HiddenManagerTab.HIDDEN_LIST,
                activeColor = AccentCyan,
                onClick = { activeTab = HiddenManagerTab.HIDDEN_LIST }
            )
            HiddenFilterChip(
                label = "動画",
                selected = activeTab == HiddenManagerTab.PICK_VIDEOS,
                activeColor = VideoRed,
                onClick = { activeTab = HiddenManagerTab.PICK_VIDEOS }
            )
            HiddenFilterChip(
                label = "曲",
                selected = activeTab == HiddenManagerTab.PICK_SONGS,
                activeColor = SongBlue,
                onClick = { activeTab = HiddenManagerTab.PICK_SONGS }
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        when (activeTab) {
            HiddenManagerTab.HIDDEN_LIST -> {
                if (hiddenVideos.isEmpty() && hiddenAudios.isEmpty()) {
                    EmptyHiddenPlaceholder()
                } else {
                    val orderedUris = remember(hiddenVideos, hiddenAudios) {
                        buildList(hiddenVideos.size + hiddenAudios.size) {
                            hiddenVideos.forEach { add(it.uriString) }
                            hiddenAudios.forEach { add(it.uriString) }
                        }
                    }
                    RangeSelectableHiddenList(
                        tabKey = HiddenManagerTab.HIDDEN_LIST,
                        orderedUris = orderedUris,
                        selection = selectedToUnhide,
                        onSelectionChange = { selectedToUnhide = it },
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = hiddenVideos,
                            key = { "hv:${it.uriString}" },
                            contentType = { "hidden_video" }
                        ) { video ->
                            val checked = video.uriString in selectedToUnhide
                            val meta = if (showArtistName && video.artist.isNotBlank()) {
                                "${video.artist} • ${video.durationText}"
                            } else {
                                video.durationText
                            }
                            HiddenSelectableRow(
                                title = video.title,
                                subtitle = meta,
                                badge = "動画",
                                uriString = video.uriString,
                                albumId = null,
                                isVideo = true,
                                showThumb = showVideoThumbnails,
                                checked = checked,
                                onRowClick = { onPlayHiddenVideo(video) },
                                onToggleCheck = {
                                    selectedToUnhide = if (checked) {
                                        selectedToUnhide - video.uriString
                                    } else {
                                        selectedToUnhide + video.uriString
                                    }
                                },
                                modifier = Modifier.animateItem()
                            )
                        }
                        items(
                            items = hiddenAudios,
                            key = { "ha:${it.uriString}" },
                            contentType = { "hidden_audio" }
                        ) { audio ->
                            val checked = audio.uriString in selectedToUnhide
                            val meta = if (showArtistName && audio.artist.isNotBlank()) {
                                "${audio.artist} • ${audio.durationText}"
                            } else {
                                audio.durationText
                            }
                            HiddenSelectableRow(
                                title = audio.title,
                                subtitle = meta,
                                badge = "曲",
                                uriString = audio.uriString,
                                albumId = audio.albumId,
                                isVideo = false,
                                showThumb = true,
                                checked = checked,
                                onRowClick = { onPlayHiddenSong(audio) },
                                onToggleCheck = {
                                    selectedToUnhide = if (checked) {
                                        selectedToUnhide - audio.uriString
                                    } else {
                                        selectedToUnhide + audio.uriString
                                    }
                                },
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }

            HiddenManagerTab.PICK_VIDEOS -> {
                if (visibleVideos.isEmpty()) {
                    EmptyHiddenPlaceholder()
                } else {
                    val orderedUris = remember(visibleVideos) {
                        visibleVideos.map { it.uriString }
                    }
                    RangeSelectableHiddenList(
                        tabKey = HiddenManagerTab.PICK_VIDEOS,
                        orderedUris = orderedUris,
                        selection = selectedToHide,
                        onSelectionChange = { selectedToHide = it },
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = visibleVideos,
                            key = { "pv:${it.uriString}" },
                            contentType = { "pick_video" }
                        ) { video ->
                            val checked = video.uriString in selectedToHide
                            val meta = if (showArtistName && video.artist.isNotBlank()) {
                                "${video.artist} • ${video.durationText}"
                            } else {
                                video.durationText
                            }
                            val toggle = {
                                selectedToHide = if (checked) {
                                    selectedToHide - video.uriString
                                } else {
                                    selectedToHide + video.uriString
                                }
                            }
                            HiddenSelectableRow(
                                title = video.title,
                                subtitle = meta,
                                badge = null,
                                uriString = video.uriString,
                                albumId = null,
                                isVideo = true,
                                showThumb = showVideoThumbnails,
                                checked = checked,
                                onRowClick = toggle,
                                onToggleCheck = toggle,
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }

            HiddenManagerTab.PICK_SONGS -> {
                if (visibleAudios.isEmpty()) {
                    EmptyHiddenPlaceholder()
                } else {
                    val orderedUris = remember(visibleAudios) {
                        visibleAudios.map { it.uriString }
                    }
                    RangeSelectableHiddenList(
                        tabKey = HiddenManagerTab.PICK_SONGS,
                        orderedUris = orderedUris,
                        selection = selectedToHide,
                        onSelectionChange = { selectedToHide = it },
                        modifier = Modifier.fillMaxSize()
                    ) {
                        items(
                            items = visibleAudios,
                            key = { "pa:${it.uriString}" },
                            contentType = { "pick_audio" }
                        ) { audio ->
                            val checked = audio.uriString in selectedToHide
                            val meta = if (showArtistName && audio.artist.isNotBlank()) {
                                "${audio.artist} • ${audio.durationText}"
                            } else {
                                audio.durationText
                            }
                            val toggle = {
                                selectedToHide = if (checked) {
                                    selectedToHide - audio.uriString
                                } else {
                                    selectedToHide + audio.uriString
                                }
                            }
                            HiddenSelectableRow(
                                title = audio.title,
                                subtitle = meta,
                                badge = null,
                                uriString = audio.uriString,
                                albumId = audio.albumId,
                                isVideo = false,
                                showThumb = true,
                                checked = checked,
                                onRowClick = toggle,
                                onToggleCheck = toggle,
                                modifier = Modifier.animateItem()
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyHiddenPlaceholder() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "0件",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )
    }
}

/**
 * LazyColumn supporting Google Photos-style long-press + vertical drag range selection with
 * silky 120FPS edge auto-scrolling, while preserving normal tap & normal finger scrolling.
 */
@Composable
private fun RangeSelectableHiddenList(
    tabKey: HiddenManagerTab,
    orderedUris: List<String>,
    selection: Set<String>,
    onSelectionChange: (Set<String>) -> Unit,
    modifier: Modifier = Modifier,
    content: LazyListScope.() -> Unit
) {
    val listState = rememberLazyListState()
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    val latestOrderedUris by rememberUpdatedState(orderedUris)
    val latestSelection by rememberUpdatedState(selection)
    val latestOnSelectionChange by rememberUpdatedState(onSelectionChange)

    var viewportHeightPx by remember(tabKey) { mutableFloatStateOf(0f) }
    var isRangeDragging by remember(tabKey) { mutableStateOf(false) }
    var dragPointerY by remember(tabKey) { mutableFloatStateOf(0f) }
    var dragStartIndex by remember(tabKey) { mutableIntStateOf(-1) }
    var dragCurrentIndex by remember(tabKey) { mutableIntStateOf(-1) }
    var dragTargetSelect by remember(tabKey) { mutableStateOf(true) }
    var dragBaseSelection by remember(tabKey) { mutableStateOf<Set<String>>(emptySet()) }

    val edgeZonePx = with(density) { 80.dp.toPx() }
    val maxScrollPxPerSec = with(density) { 1_150.dp.toPx() }

    // 120FPS edge auto-scroll loop while finger is held near top or bottom edge during range drag
    LaunchedEffect(isRangeDragging, tabKey) {
        if (!isRangeDragging) return@LaunchedEffect
        var lastFrameMs = withFrameMillis { it }
        while (true) {
            val nowMs = withFrameMillis { it }
            val dtSec = ((nowMs - lastFrameMs).coerceIn(1L, 50L)) / 1000f
            lastFrameMs = nowMs

            val h = viewportHeightPx
            val y = dragPointerY
            val speedFactor = when {
                h <= 0f -> 0f
                y < edgeZonePx -> -((edgeZonePx - y) / edgeZonePx).coerceIn(0f, 1.5f)
                y > h - edgeZonePx -> ((y - (h - edgeZonePx)) / edgeZonePx).coerceIn(0f, 1.5f)
                else -> 0f
            }
            if (speedFactor != 0f) {
                val curved = sign(speedFactor) * (0.65f * speedFactor * speedFactor + 0.35f * abs(speedFactor))
                val scrolled = listState.scrollBy(curved * maxScrollPxPerSec * dtSec)
                if (scrolled != 0f && dragStartIndex >= 0) {
                    val uris = latestOrderedUris
                    val hitIdx = findHitItemIndex(listState, y, uris.size)
                    if (hitIdx != null && hitIdx != dragCurrentIndex) {
                        dragCurrentIndex = hitIdx
                        latestOnSelectionChange(
                            HiddenRangeSelector.applyRange(
                                baseSelection = dragBaseSelection,
                                orderedUris = uris,
                                startIndex = dragStartIndex,
                                currentIndex = hitIdx,
                                select = dragTargetSelect
                            )
                        )
                    }
                }
            }
        }
    }

    LazyColumn(
        state = listState,
        userScrollEnabled = !isRangeDragging,
        modifier = modifier
            .onSizeChanged { viewportHeightPx = it.height.toFloat() }
            .pointerInput(listState, tabKey) {
                val touchSlop = viewConfiguration.touchSlop
                val longPressTimeoutMs = viewConfiguration.longPressTimeoutMillis

                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val downPos = down.position
                    val pointerId = down.id

                    // Wait for long-press timeout while yielding to normal taps and normal scrolls
                    var canceledBeforeLongPress = false
                    withTimeoutOrNull(longPressTimeoutMs) {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            val change = event.changes.firstOrNull { it.id == pointerId }
                            if (change == null || !change.pressed || change.changedToUpIgnoreConsumed()) {
                                canceledBeforeLongPress = true
                                break
                            }
                            val dx = change.position.x - downPos.x
                            val dy = change.position.y - downPos.y
                            if (hypot(dx, dy) > touchSlop || change.isConsumed) {
                                canceledBeforeLongPress = true
                                break
                            }
                        }
                    }

                    if (canceledBeforeLongPress) return@awaitEachGesture

                    val startUris = latestOrderedUris
                    val startHit = findHitItemIndex(listState, downPos.y, startUris.size)
                        ?: return@awaitEachGesture
                    if (startHit !in startUris.indices) return@awaitEachGesture

                    // Long press confirmed -> enter range-selection drag mode
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    val startUri = startUris[startHit]
                    val currentSel = latestSelection
                    val targetSelect = startUri !in currentSel
                    dragBaseSelection = currentSel
                    dragStartIndex = startHit
                    dragCurrentIndex = startHit
                    dragTargetSelect = targetSelect
                    dragPointerY = downPos.y
                    isRangeDragging = true
                    latestOnSelectionChange(
                        HiddenRangeSelector.applyRange(
                            baseSelection = currentSel,
                            orderedUris = startUris,
                            startIndex = startHit,
                            currentIndex = startHit,
                            select = targetSelect
                        )
                    )

                    try {
                        while (true) {
                            // Intercept on Initial pass so LazyColumn scroll & row clickable never steal/fire
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull { it.id == pointerId }
                                ?: event.changes.firstOrNull()
                                ?: break

                            change.consume()
                            if (!change.pressed || change.changedToUpIgnoreConsumed()) {
                                break
                            }

                            val y = change.position.y
                            dragPointerY = y
                            val uris = latestOrderedUris
                            val hitIdx = findHitItemIndex(listState, y, uris.size)
                            if (hitIdx != null && hitIdx != dragCurrentIndex) {
                                dragCurrentIndex = hitIdx
                                latestOnSelectionChange(
                                    HiddenRangeSelector.applyRange(
                                        baseSelection = dragBaseSelection,
                                        orderedUris = uris,
                                        startIndex = dragStartIndex,
                                        currentIndex = hitIdx,
                                        select = dragTargetSelect
                                    )
                                )
                            }
                        }
                    } finally {
                        isRangeDragging = false
                        dragStartIndex = -1
                        dragCurrentIndex = -1
                    }
                }
            },
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
        content = content
    )
}

private fun findHitItemIndex(
    listState: LazyListState,
    pointerY: Float,
    itemCount: Int
): Int? {
    if (itemCount <= 0) return null
    val layoutInfo = listState.layoutInfo
    val visible = layoutInfo.visibleItemsInfo
    if (visible.isEmpty()) return null

    // Convert pointer Y (LazyColumn viewport coordinates) into LazyList content coordinates
    val contentY = pointerY + layoutInfo.viewportStartOffset

    for (info in visible) {
        if (contentY >= info.offset && contentY <= info.offset + info.size) {
            return info.index.coerceIn(0, itemCount - 1)
        }
    }
    val first = visible.first()
    if (contentY < first.offset) {
        return first.index.coerceIn(0, itemCount - 1)
    }
    val last = visible.last()
    if (contentY > last.offset + last.size) {
        return last.index.coerceIn(0, itemCount - 1)
    }
    return visible.minByOrNull { info ->
        abs((info.offset + info.size * 0.5f) - contentY)
    }?.index?.coerceIn(0, itemCount - 1)
}

@Composable
private fun HiddenFilterChip(
    label: String,
    selected: Boolean,
    activeColor: Color,
    onClick: () -> Unit
) {
    val bg by animateColorAsState(
        targetValue = if (selected) activeColor.copy(alpha = 0.20f) else SurfaceDark,
        animationSpec = tween(140),
        label = "hiddenChipBg"
    )
    val border by animateColorAsState(
        targetValue = if (selected) activeColor else SurfaceHairline,
        animationSpec = tween(140),
        label = "hiddenChipBorder"
    )
    Box(
        modifier = Modifier
            .height(30.dp)
            .clip(HiddenChipShape)
            .background(bg)
            .border(0.5.dp, border, HiddenChipShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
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

@Composable
private fun HiddenSelectableRow(
    title: String,
    subtitle: String,
    badge: String?,
    uriString: String,
    albumId: Long?,
    isVideo: Boolean,
    showThumb: Boolean,
    checked: Boolean,
    onRowClick: () -> Unit,
    onToggleCheck: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = if (isVideo) VideoRed else SongBlue
    val bgColor by animateColorAsState(
        targetValue = if (checked) accent.copy(alpha = 0.16f) else SurfaceDark,
        animationSpec = tween(110),
        label = "hiddenRowBg"
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(HiddenRowShape)
            .background(bgColor)
            .border(0.5.dp, if (checked) accent.copy(alpha = 0.55f) else SurfaceHairline, HiddenRowShape)
            .clickable(onClick = onRowClick)
            .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (showThumb) {
            MediaThumbnail(
                uriString = uriString,
                albumId = albumId,
                isVideo = isVideo,
                size = 46.dp,
                cornerRadius = 8.dp
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (checked) FontWeight.Bold else FontWeight.Medium,
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (badge != null) {
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                        modifier = Modifier
                            .clip(HiddenBadgeShape)
                            .background(accent.copy(alpha = 0.16f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(modifier = Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable(onClick = onToggleCheck),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (checked) AccentCyan else TextSecondary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
