package com.aii.player.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aii.player.data.model.AudioSignalPathState
import com.aii.player.data.model.PipelineVerificationReport
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.FailMuted
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextPrimary
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VerifiedTeal

@Immutable
private data class VerificationItemRow(
    val id: String,
    val name: String,
    val passed: Boolean?
)

private val VerifyRowShape = RoundedCornerShape(14.dp)
private val VerifyBadgeShape = RoundedCornerShape(999.dp)

/**
 * Settings overlay hosting display & PiP preferences (artist name, video thumbnails, video PiP)
 * and pass/fail-only lossless verification items on true zero-emission OLED black.
 */
@Composable
fun VerificationScreen(
    signalPath: AudioSignalPathState,
    report: PipelineVerificationReport?,
    isVerifying: Boolean,
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    pipEnabled: Boolean,
    onToggleShowArtistName: (Boolean) -> Unit,
    onToggleShowVideoThumbnails: (Boolean) -> Unit,
    onTogglePipEnabled: (Boolean) -> Unit,
    onRunSelfTest: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    LaunchedEffect(Unit) {
        if (report == null && !isVerifying) {
            onRunSelfTest()
        }
    }

    val rows = remember(signalPath.isStrictPassthroughValid, report) {
        val r48 = report?.results?.getOrNull(0)?.isBitExact
        val r44 = report?.results?.getOrNull(1)?.isBitExact
        val neg = report?.negativeControlDetectedAlteration
        listOf(
            VerificationItemRow("passthrough", "パススルー", signalPath.isStrictPassthroughValid),
            VerificationItemRow("pcm48k", "48kHz 無劣化", r48),
            VerificationItemRow("pcm44k", "44.1kHz 無劣化", r44),
            VerificationItemRow("control", "改変検知", neg)
        )
    }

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
                    text = "設定",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary
                )
            }
            IconButton(
                onClick = onRunSelfTest,
                enabled = !isVerifying
            ) {
                if (isVerifying) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = AccentCyan
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "再検証",
                        tint = TextPrimary
                    )
                }
            }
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
            items(
                items = rows,
                key = { it.id },
                contentType = { "verify_item" }
            ) { item ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(VerifyRowShape)
                        .background(SurfaceDark)
                        .border(0.5.dp, SurfaceHairline, VerifyRowShape)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary
                    )
                    VerdictBadge(passed = item.passed, isRunning = isVerifying && item.passed == null)
                }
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
            .clip(VerifyRowShape)
            .background(SurfaceDark)
            .border(0.5.dp, SurfaceHairline, VerifyRowShape)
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

@Composable
private fun VerdictBadge(
    passed: Boolean?,
    isRunning: Boolean
) {
    AnimatedContent(
        targetState = passed,
        transitionSpec = {
            (fadeIn() + scaleIn(
                initialScale = 0.85f,
                animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium)
            )) togetherWith fadeOut()
        },
        label = "verdictBadge"
    ) { state ->
        when {
            state == true -> {
                Text(
                    text = "合格",
                    color = VerifiedTeal,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(VerifyBadgeShape)
                        .background(VerifiedTeal.copy(alpha = 0.16f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
            state == false -> {
                Text(
                    text = "不合格",
                    color = FailMuted,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(VerifyBadgeShape)
                        .background(FailMuted.copy(alpha = 0.18f))
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                )
            }
            isRunning -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = AccentCyan
                )
            }
            else -> {
                Text(
                    text = "-",
                    color = TextPrimary,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}
