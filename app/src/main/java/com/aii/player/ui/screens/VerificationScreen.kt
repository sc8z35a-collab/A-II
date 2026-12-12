package com.aii.player.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextPrimary
import com.aii.player.ui.theme.TextSecondary

private val SettingRowShape = RoundedCornerShape(14.dp)

/**
 * Pure zero-emission OLED black Settings overlay:
 * - Artist name visibility toggle
 * - Video thumbnail visibility toggle
 * - Picture-in-Picture toggle
 * - Auto-hide player UI during playback toggle
 */
@Composable
fun VerificationScreen(
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    pipEnabled: Boolean,
    autoHidePlayerUi: Boolean,
    onToggleShowArtistName: (Boolean) -> Unit,
    onToggleShowVideoThumbnails: (Boolean) -> Unit,
    onTogglePipEnabled: (Boolean) -> Unit,
    onToggleAutoHidePlayerUi: (Boolean) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(BgDark)
            .pointerInput(Unit) {}
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "戻る",
                    tint = TextPrimary
                )
            }
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "設定",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item(key = "toggle_artist") {
                SettingToggleRow(
                    label = "アーティスト名",
                    checked = showArtistName,
                    onCheckedChange = onToggleShowArtistName
                )
            }
            item(key = "toggle_video_thumb") {
                SettingToggleRow(
                    label = "動画サムネイル",
                    checked = showVideoThumbnails,
                    onCheckedChange = onToggleShowVideoThumbnails
                )
            }
            item(key = "toggle_pip") {
                SettingToggleRow(
                    label = "ピクチャインピクチャ",
                    checked = pipEnabled,
                    onCheckedChange = onTogglePipEnabled
                )
            }
            item(key = "toggle_auto_hide_ui") {
                SettingToggleRow(
                    label = "再生時にUIを自動で隠す",
                    checked = autoHidePlayerUi,
                    onCheckedChange = onToggleAutoHidePlayerUi
                )
            }
            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SettingToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SettingRowShape)
            .background(SurfaceDark)
            .border(0.5.dp, SurfaceHairline, SettingRowShape)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = TextPrimary
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = AccentCyan,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = SurfaceHairline,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}
