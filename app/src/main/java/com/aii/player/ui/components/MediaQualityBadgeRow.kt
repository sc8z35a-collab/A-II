package com.aii.player.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aii.player.data.model.MediaQualityBadges
import com.aii.player.ui.theme.QualityAqua

private val QualityBadgeShape = RoundedCornerShape(3.dp)

/**
 * Compact rectangular light-blue quality badges displayed on the left of the video playback UI:
 * - HI RES: video resolution >= 2K
 * - HI AUDIO: audio bitrate >= 270 kbps
 */
@Composable
fun MediaQualityBadgeRow(
    badges: MediaQualityBadges,
    modifier: Modifier = Modifier
) {
    if (!badges.hasAny) return

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        if (badges.isHiRes) {
            QualityBadgeChip(label = "HI RES")
        }
        if (badges.isHiAudio) {
            QualityBadgeChip(label = "HI AUDIO")
        }
    }
}

@Composable
private fun QualityBadgeChip(label: String) {
    Text(
        text = label,
        color = QualityAqua,
        fontSize = 8.5.sp,
        lineHeight = 10.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.4.sp,
        modifier = Modifier
            .clip(QualityBadgeShape)
            .background(QualityAqua.copy(alpha = 0.16f))
            .border(0.6.dp, QualityAqua.copy(alpha = 0.85f), QualityBadgeShape)
            .padding(horizontal = 5.dp, vertical = 1.5.dp)
    )
}
