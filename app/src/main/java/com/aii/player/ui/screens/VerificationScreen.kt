package com.aii.player.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aii.player.data.model.AudioSignalPathState
import com.aii.player.data.model.PipelineVerificationReport
import com.aii.player.ui.theme.AccentBlue
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceHairline
import com.aii.player.ui.theme.TextPrimary
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VerifiedGreen
import com.aii.player.ui.theme.VideoRed

private val SettingRowShape = RoundedCornerShape(14.dp)

/**
 * Pure OLED black Settings & Real-Time Audio Diagnostics / Manual Pipeline Verification overlay:
 * - Display & playback toggles
 * - Live measured AudioSignalPathState from AudioDiagnosticsMonitor (never auto-runs tests on open)
 * - Manual button triggering real WavExtractor -> LosslessRenderersFactory -> DefaultAudioSink -> AudioOutput.write() check
 */
@Composable
fun VerificationScreen(
    showArtistName: Boolean,
    showVideoThumbnails: Boolean,
    pipEnabled: Boolean,
    autoHidePlayerUi: Boolean,
    signalPath: AudioSignalPathState,
    verificationReport: PipelineVerificationReport?,
    isRunningVerification: Boolean,
    onToggleShowArtistName: (Boolean) -> Unit,
    onToggleShowVideoThumbnails: (Boolean) -> Unit,
    onTogglePipEnabled: (Boolean) -> Unit,
    onToggleAutoHidePlayerUi: (Boolean) -> Unit,
    onRunVerification: () -> Unit,
    onManageAccess: (() -> Unit)?,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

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
                text = "設定・オーディオ診断",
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
            if (onManageAccess != null) {
                item(key = "media_access") {
                    OutlinedButton(onClick = onManageAccess) {
                        Text("音楽・動画へのアクセスを管理", color = AccentBlue)
                    }
                }
            }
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
            item(key = "live_signal_path") {
                Spacer(modifier = Modifier.height(6.dp))
                LiveAudioDiagnosticsCard(signalPath = signalPath)
            }
            item(key = "manual_pipeline_verify") {
                ManualPipelineVerificationCard(
                    report = verificationReport,
                    isRunning = isRunningVerification,
                    onRun = onRunVerification,
                    onCopyReport = { text ->
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("A-II Verification Report", text))
                        Toast.makeText(context, "検証レポートをコピーしました", Toast.LENGTH_SHORT).show()
                    }
                )
            }
            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun LiveAudioDiagnosticsCard(signalPath: AudioSignalPathState) {
    val locale = LocalConfiguration.current.locales[0]
    val passthroughColor = when {
        !signalPath.hasComparableFormats -> TextSecondary
        signalPath.isStrictPassthroughValid -> VerifiedGreen
        else -> VideoRed
    }
    val passthroughLabel = when {
        !signalPath.hasComparableFormats -> "判定不可"
        signalPath.isStrictPassthroughValid -> "形式一致・等倍・等ゲイン"
        else -> "形式変換または再生条件の変更あり"
    }
    val usbBitPerfectLabel = when {
        signalPath.usbBitPerfectSupported == null -> "USB出力未確認"
        signalPath.usbBitPerfectApplied == true -> "優先設定済 (BIT_PERFECT)"
        signalPath.usbBitPerfectSupported == true -> "対応 (未適用)"
        else -> "非対応"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SettingRowShape)
            .background(SurfaceDark)
            .border(0.5.dp, SurfaceHairline, SettingRowShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "リアルタイム音声経路 (実測)",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            )
            Text(
                text = if (signalPath.isPlaying) "再生中" else "停止中",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = if (signalPath.isPlaying) VerifiedGreen else TextSecondary
            )
        }
        HorizontalDivider(color = SurfaceHairline, thickness = 0.5.dp)

        DiagnosticRow("入力とAudioTrackの比較", passthroughLabel, valueColor = passthroughColor)
        DiagnosticRow(
            "ソース",
            if (signalPath.activeTitle.isNotBlank()) "${signalPath.sourceKindLabel} / ${signalPath.activeTitle}" else "-"
        )
        DiagnosticRow("デコーダ", signalPath.decoderName)
        DiagnosticRow(
            "入力フォーマット",
            if (signalPath.inputSampleRateHz > 0) {
                "${signalPath.inputMimeType} • ${signalPath.inputSampleRateHz}Hz • ${signalPath.inputChannelCount}ch • ${signalPath.inputPcmEncoding}"
            } else {
                signalPath.inputMimeType
            }
        )
        DiagnosticRow(
            "AudioTrack出力",
            if (signalPath.audioTrackSampleRateHz > 0) {
                "${signalPath.audioTrackSampleRateHz}Hz • ${signalPath.audioTrackEncoding} • ${signalPath.audioTrackChannelConfig} (${signalPath.audioTrackBufferSizeBytes}B)"
            } else {
                "-"
            }
        )
        DiagnosticRow(
            "追加DSP / Gain / Speed",
            "追加DSP=${if (signalPath.audioProcessorCount >= 0) signalPath.audioProcessorCount else "-"} / Gain=${String.format(locale, "%.2f", signalPath.playerVolumeGain)} / ${String.format(locale, "%.2fx", signalPath.playbackSpeed)}"
        )
        DiagnosticRow(
            "出力先 (${signalPath.routingSourceLabel})",
            "${signalPath.outputDeviceName} [${signalPath.outputDeviceType}]"
        )
        DiagnosticRow(
            "OS標準レート / Buffer",
            if (signalPath.systemOutputSampleRateHz > 0) {
                "${signalPath.systemOutputSampleRateHz}Hz / ${signalPath.systemFramesPerBuffer} frames"
            } else {
                "-"
            }
        )
        DiagnosticRow(
            "USB DAC Bit-Perfect",
            usbBitPerfectLabel,
            valueColor = if (signalPath.usbBitPerfectApplied == true) VerifiedGreen else TextPrimary
        )
    }
}

@Composable
private fun ManualPipelineVerificationCard(
    report: PipelineVerificationReport?,
    isRunning: Boolean,
    onRun: () -> Unit,
    onCopyReport: (String) -> Unit
) {
    val locale = LocalConfiguration.current.locales[0]
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SettingRowShape)
            .background(SurfaceDark)
            .border(0.5.dp, SurfaceHairline, SettingRowShape)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "アプリ内のPCM出力検証",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = TextPrimary
        )
        Text(
            text = "16bit WAV（48 / 44.1 kHz）の先頭20msを除き、アプリ内で AudioOutput.write() に届く値を比較します。OSやDACの出力は測定対象外です。",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = onRun,
                enabled = !isRunning,
                colors = ButtonDefaults.buttonColors(
                    containerColor = AccentBlue,
                    contentColor = Color.White
                ),
                modifier = Modifier.weight(1f)
            ) {
                if (isRunning) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("検証中...")
                } else {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("実パイプライン検証を実行")
                }
            }
            if (report != null) {
                OutlinedButton(
                    onClick = { onCopyReport(report.toPlainTextReport()) },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ContentCopy,
                        contentDescription = "コピー",
                        tint = AccentBlue,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        if (report != null) {
            HorizontalDivider(color = SurfaceHairline, thickness = 0.5.dp)
            val overallPass = report.allLosslessChecksPassed && report.negativeControlDetectedAlteration
            DiagnosticRow(
                "総合判定",
                if (overallPass) "PASS (ビット完全一致 + 1LSB検知正常)" else "FAIL",
                valueColor = if (overallPass) VerifiedGreen else VideoRed
            )
            DiagnosticRow("検証経路", report.verifiedPipelinePath)
            DiagnosticRow(
                "実行環境",
                "${report.deviceManufacturer} ${report.deviceModel} (Android ${report.androidRelease} / API ${report.sdkInt})"
            )
            DiagnosticRow(
                "実測パラメータ",
                "追加DSP=${report.audioProcessorCount} / Gain=${String.format(locale, "%.4f", report.playerGain)} / Speed=${String.format(locale, "%.2fx", report.playbackSpeed)}"
            )
            for (r in report.results) {
                DiagnosticRow(
                    r.testLabel,
                    "${if (r.isBitExact) "PASS" else "FAIL"} • ${String.format(locale, "%.4f%%", r.bitMatchPercent)} • Err=${r.maxAbsErrorLsb}LSB • ${r.formattedNullResidual()}",
                    valueColor = if (r.isBitExact) VerifiedGreen else VideoRed
                )
            }
            val neg = report.negativeControlResult
            DiagnosticRow(
                neg.testLabel,
                "${if (report.negativeControlDetectedAlteration) "PASS (劣化検知)" else "FAIL"} • Err=${neg.maxAbsErrorLsb}LSB • ${neg.formattedNullResidual()}",
                valueColor = if (report.negativeControlDetectedAlteration) VerifiedGreen else VideoRed
            )
        }
    }
}

@Composable
private fun DiagnosticRow(
    label: String,
    value: String,
    valueColor: Color = TextPrimary
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = TextSecondary
        )
        Text(
            text = value,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            color = valueColor
        )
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
                checkedTrackColor = AccentBlue,
                uncheckedThumbColor = TextSecondary,
                uncheckedTrackColor = SurfaceHairline,
                uncheckedBorderColor = Color.Transparent
            )
        )
    }
}
