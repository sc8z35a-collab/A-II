package com.aii.player.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aii.player.data.model.AudioItem
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.SurfaceVariantDark
import com.aii.player.ui.theme.TextSecondary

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
    var selectedAudioUri by remember { mutableStateOf(initialAudio?.uriString) }
    var selectedVideoUri by remember { mutableStateOf(initialVideo?.uriString) }
    var offsetMs by remember { mutableLongStateOf(initialOffsetMs) }
    var filterText by remember { mutableStateOf("") }

    val selectingVideo = initialAudio != null && initialVideo == null
    val selectingAudio = initialVideo != null && initialAudio == null

    val filteredVideos = remember(allVideos, filterText) {
        if (filterText.isBlank()) allVideos
        else allVideos.filter {
            it.title.contains(filterText, ignoreCase = true) ||
                it.displayName.contains(filterText, ignoreCase = true)
        }
    }

    val filteredAudios = remember(allAudios, filterText) {
        if (filterText.isBlank()) allAudios
        else allAudios.filter {
            it.title.contains(filterText, ignoreCase = true) ||
                it.artist.contains(filterText, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "リンク",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (selectingVideo || selectingAudio) {
                    OutlinedTextField(
                        value = filterText,
                        onValueChange = { filterText = it },
                        placeholder = { Text("検索") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }

                if (selectingVideo) {
                    LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
                        items(filteredVideos, key = { it.uriString }) { video ->
                            val isSelected = video.uriString == selectedVideoUri
                            SelectableMediaRow(
                                title = video.title,
                                subtitle = formatDurationMs(video.durationMs),
                                uriString = video.uriString,
                                isVideo = true,
                                isSelected = isSelected,
                                onClick = { selectedVideoUri = video.uriString }
                            )
                        }
                    }
                } else if (selectingAudio) {
                    LazyColumn(modifier = Modifier.heightIn(max = 220.dp)) {
                        items(filteredAudios, key = { it.uriString }) { audio ->
                            val isSelected = audio.uriString == selectedAudioUri
                            SelectableMediaRow(
                                title = audio.title,
                                subtitle = formatDurationMs(audio.durationMs),
                                uriString = audio.uriString,
                                albumId = audio.albumId,
                                isVideo = false,
                                isSelected = isSelected,
                                onClick = { selectedAudioUri = audio.uriString }
                            )
                        }
                    }
                } else {
                    Text(
                        text = initialAudio?.title ?: "-",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = initialVideo?.title ?: "-",
                        style = MaterialTheme.typography.bodySmall,
                        color = AccentRose,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider()
                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "オフセット ${formatOffsetMs(offsetMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = AccentCyan
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    FilledTonalButton(
                        onClick = { offsetMs -= 1000L },
                        modifier = Modifier.weight(1f)
                    ) { Text("-1s", style = MaterialTheme.typography.labelSmall) }
                    FilledTonalButton(
                        onClick = { offsetMs -= 100L },
                        modifier = Modifier.weight(1f)
                    ) { Text("-0.1s", style = MaterialTheme.typography.labelSmall) }
                    FilledTonalButton(
                        onClick = { offsetMs = 0L },
                        modifier = Modifier.weight(1f)
                    ) { Text("0", style = MaterialTheme.typography.labelSmall) }
                    FilledTonalButton(
                        onClick = { offsetMs += 100L },
                        modifier = Modifier.weight(1f)
                    ) { Text("+0.1s", style = MaterialTheme.typography.labelSmall) }
                    FilledTonalButton(
                        onClick = { offsetMs += 1000L },
                        modifier = Modifier.weight(1f)
                    ) { Text("+1s", style = MaterialTheme.typography.labelSmall) }
                }

                if (existingPairAudioUri != null && onUnlink != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            onUnlink(existingPairAudioUri)
                            onDismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.LinkOff, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("解除")
                    }
                }
            }
        },
        confirmButton = {
            val aUri = selectedAudioUri
            val vUri = selectedVideoUri
            TextButton(
                enabled = aUri != null && vUri != null,
                onClick = {
                    if (aUri != null && vUri != null) {
                        onConfirm(aUri, vUri, offsetMs)
                        onDismiss()
                    }
                }
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

@Composable
private fun SelectableMediaRow(
    title: String,
    subtitle: String,
    uriString: String,
    albumId: Long? = null,
    isVideo: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        color = if (isSelected) AccentCyan.copy(alpha = 0.16f) else SurfaceVariantDark
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MediaThumbnail(
                uriString = uriString,
                albumId = albumId,
                isVideo = isVideo,
                size = 40.dp,
                cornerRadius = 8.dp
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = AccentCyan
                )
            }
        }
    }
}

fun formatOffsetMs(offsetMs: Long): String {
    val sign = if (offsetMs > 0L) "+" else if (offsetMs < 0L) "-" else ""
    val absMs = kotlin.math.abs(offsetMs)
    val sec = absMs / 1000L
    val rem = absMs % 1000L
    return "${sign}${sec}.${String.format("%03d", rem)}s"
}
