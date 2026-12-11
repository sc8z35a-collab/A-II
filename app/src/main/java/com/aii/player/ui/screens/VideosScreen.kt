package com.aii.player.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.aii.player.data.model.MediaPair
import com.aii.player.data.model.VideoItem
import com.aii.player.ui.components.MediaThumbnail
import com.aii.player.ui.components.formatDurationMs
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.TextSecondary

@Composable
fun VideosScreen(
    videos: List<VideoItem>,
    audios: List<AudioItem>,
    labeledVideoUris: Set<String>,
    pairs: List<MediaPair>,
    hasPermission: Boolean,
    onRefresh: () -> Unit,
    onRequestPermission: () -> Unit,
    onToggleSongLabel: (videoUri: String, checked: Boolean) -> Unit,
    onPlayVideo: (VideoItem) -> Unit,
    onLinkVideoToAudio: (VideoItem) -> Unit,
    modifier: Modifier = Modifier
) {
    var query by remember { mutableStateOf("") }
    val audioByUri = remember(audios) { audios.associateBy { it.uriString } }
    val pairByVideoUri = remember(pairs) { pairs.associateBy { it.videoUri } }

    val filtered = remember(videos, query) {
        if (query.isBlank()) videos
        else videos.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.displayName.contains(query, ignoreCase = true) ||
                it.relativePath.contains(query, ignoreCase = true)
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
            Column {
                Text(
                    text = "動画から「曲」を選択",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "チェックで曲一覧に追加 • リンクボタンで音楽ファイルと同一曲化",
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentRose
                )
            }
            IconButton(onClick = onRefresh) {
                Icon(Icons.Rounded.Refresh, contentDescription = "動画を再スキャン")
            }
        }

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            placeholder = { Text("動画タイトル・フォルダで検索") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        )

        Spacer(modifier = Modifier.height(8.dp))

        if (!hasPermission) {
            EmptyStateBox(
                title = "動画一覧の読み込み権限が必要です",
                message = "端末内の動画を表示して「曲」ラベルを付けるため、メディアアクセスを許可してください。",
                actionLabel = "権限を許可する",
                onAction = onRequestPermission
            )
        } else if (filtered.isEmpty()) {
            EmptyStateBox(
                title = "動画が見つかりません",
                message = "端末内にMP4/MKV/WebMなどの動画ファイルがある場合、再スキャンをお試しください。",
                actionLabel = "再スキャン",
                onAction = onRefresh
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filtered, key = { it.uriString }) { video ->
                    val pair = pairByVideoUri[video.uriString]
                    val pairedAudioTitle = pair?.let { audioByUri[it.audioUri]?.title }
                    val isChecked = (video.uriString in labeledVideoUris) || (pair != null)

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onPlayVideo(video) },
                        color = if (isChecked) AccentRose.copy(alpha = 0.11f) else SurfaceDark
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { checked ->
                                    onToggleSongLabel(video.uriString, checked)
                                },
                                colors = CheckboxDefaults.colors(
                                    checkedColor = AccentRose,
                                    checkmarkColor = MaterialTheme.colorScheme.onSecondary
                                )
                            )
                            MediaThumbnail(
                                uriString = video.uriString,
                                isVideo = true,
                                size = 56.dp,
                                cornerRadius = 10.dp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = video.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val resText = if (video.width > 0 && video.height > 0) {
                                    "${video.width}×${video.height}"
                                } else {
                                    video.mimeType.substringAfter('/')
                                }
                                Text(
                                    text = "${formatDurationMs(video.durationMs)} • $resText • ${video.relativePath.trimEnd('/')}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (pairedAudioTitle != null) {
                                    Text(
                                        text = "曲とリンク済み: $pairedAudioTitle",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AccentCyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                } else if (isChecked) {
                                    Text(
                                        text = "「曲」としてライブラリ登録済み（無変換再生）",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = AccentRose
                                    )
                                }
                            }
                            IconButton(onClick = { onLinkVideoToAudio(video) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Link,
                                    contentDescription = "音楽ファイルと同一曲にリンク",
                                    tint = if (pairedAudioTitle != null) AccentCyan else TextSecondary
                                )
                            }
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(80.dp)) }
            }
        }
    }
}
