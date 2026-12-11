package com.aii.player.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aii.player.data.model.AudioSignalPathState
import com.aii.player.data.model.PcmComparisonMetrics
import com.aii.player.data.model.PipelineVerificationReport
import com.aii.player.ui.theme.AccentCyan
import com.aii.player.ui.theme.AccentRose
import com.aii.player.ui.theme.BgDark
import com.aii.player.ui.theme.SurfaceDark
import com.aii.player.ui.theme.SurfaceVariantDark
import com.aii.player.ui.theme.TextSecondary
import com.aii.player.ui.theme.VerifiedTeal

@Composable
fun VerificationScreen(
    signalPath: AudioSignalPathState,
    report: PipelineVerificationReport?,
    isVerifying: Boolean,
    onRunSelfTest: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "100%無劣化・数値証明モニタ",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Files・Googleフォトと同一のOS標準パスで再生し、アプリ側加工0%を数値検証します",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )
        }

        // Strict passthrough status banner
        item {
            val valid = signalPath.isStrictPassthroughValid
            Surface(
                color = if (valid) VerifiedTeal.copy(alpha = 0.16f) else AccentRose.copy(alpha = 0.16f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (valid) Icons.Rounded.Verified else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = if (valid) VerifiedTeal else AccentRose,
                        modifier = Modifier.size(32.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = if (valid) "アプリ側劣化 0%（厳密パススルー有効）" else "設定異常を検出",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (valid) VerifiedTeal else AccentRose
                        )
                        Text(
                            text = "AudioProcessor: ${signalPath.audioProcessorCount}段 / Gain: ${String.format("%.4f", signalPath.playerVolumeGain)} / Speed: ${String.format("%.2fx", signalPath.playbackSpeed)} / Pitch: ${String.format("%.2fx", signalPath.playbackPitch)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Real-time Signal Path Telemetry
        item {
            Surface(
                color = SurfaceDark,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "リアルタイム信号経路（再生中）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AccentCyan
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    MetricRow("再生ソース", signalPath.sourceKindLabel)
                    MetricRow("再生中タイトル", signalPath.activeTitle.ifBlank { "未再生" })
                    MetricRow("OSデコーダ", signalPath.decoderName)
                    MetricRow("入力コーデック", signalPath.inputMimeType)
                    MetricRow(
                        "入力フォーマット",
                        if (signalPath.inputSampleRateHz > 0) {
                            "${signalPath.inputSampleRateHz} Hz / ${signalPath.inputChannelCount}ch / ${signalPath.inputPcmEncoding}"
                        } else {
                            "-"
                        }
                    )
                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    MetricRow(
                        "AudioTrack 出力",
                        if (signalPath.audioTrackSampleRateHz > 0) {
                            "${signalPath.audioTrackSampleRateHz} Hz / ${signalPath.audioTrackEncoding} / ${signalPath.audioTrackChannelConfig}"
                        } else {
                            "再生開始後に表示"
                        }
                    )
                    MetricRow("AudioSession ID", if (signalPath.audioSessionId != 0) "${signalPath.audioSessionId}" else "-")
                    MetricRow("出力デバイス", "${signalPath.outputDeviceName} (${signalPath.outputDeviceType})")
                    MetricRow(
                        "OSミキサー基準レート",
                        if (signalPath.systemOutputSampleRateHz > 0) "${signalPath.systemOutputSampleRateHz} Hz" else "-"
                    )
                    MetricRow(
                        "USB Bit-Perfect HAL",
                        when (signalPath.usbBitPerfectSupported) {
                            true -> "対応（USB DAC接続中）"
                            false -> "未対応（標準ミキサー経路）"
                            null -> "USB DAC未接続（SP/BT動作中）"
                        }
                    )
                }
            }
        }

        // Bit-exact self-test trigger & results
        item {
            Surface(
                color = SurfaceDark,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "ビット完全一致セルフテスト（数値証明）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = AccentCyan
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "48kHz / 44.1kHz 16-bit ステレオ基準波形を生成し、アプリ本番と同一の Media3 WavExtractor + 0段 AudioProcessingPipeline を通した出力と元PCMをビット単位で照合します。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onRunSelfTest,
                        enabled = !isVerifying,
                        colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = BgDark),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isVerifying) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = BgDark
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("数値証明を計算中...")
                        } else {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("無劣化セルフテストを実行", fontWeight = FontWeight.Bold)
                        }
                    }

                    if (report != null) {
                        Spacer(modifier = Modifier.height(14.dp))
                        val overallOk = report.allLosslessChecksPassed && report.negativeControlDetectedAlteration
                        Surface(
                            color = if (overallOk) VerifiedTeal.copy(alpha = 0.18f) else AccentRose.copy(alpha = 0.18f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (overallOk) {
                                    "総合判定: PASS — ビット一致率 100.000000%・誤差 0 LSB・Null残差 −∞ dBFS を証明"
                                } else {
                                    "総合判定: FAIL — 数値差分が検出されました"
                                },
                                color = if (overallOk) VerifiedTeal else AccentRose,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(12.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        report.results.forEach { metric ->
                            VerificationMetricCard(metric = metric, isNegativeControl = false)
                            Spacer(modifier = Modifier.height(8.dp))
                        }
                        VerificationMetricCard(
                            metric = report.negativeControlResult,
                            isNegativeControl = true
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                cm.setPrimaryClip(ClipData.newPlainText("A-II Proof Report", report.toPlainTextReport()))
                                Toast.makeText(context, "数値証明レポートをコピーしました", Toast.LENGTH_SHORT).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("数値証明レポートをコピー")
                        }
                    }
                }
            }
        }

        // POCO F7 ADB comparison instructions
        item {
            Surface(
                color = SurfaceVariantDark,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "POCO F7実機での Files / Googleフォト対照証明（ADB）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "PCとPOCO F7をUSB接続し、同一ファイルを①Files/Googleフォト、②A-II Player で再生して同梱スクリプトを実行すると、OS内部(AudioFlinger)のサンプルレート・形式・ゲイン・エフェクト経路の完全一致を自動証明できます。",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        color = BgDark,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "python3 scripts/verify_audio_flinger.py",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = FontFamily.Monospace,
                            color = AccentCyan,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(84.dp)) }
    }
}

@Composable
private fun VerificationMetricCard(
    metric: PcmComparisonMetrics,
    isNegativeControl: Boolean
) {
    val passed = if (isNegativeControl) {
        !metric.isBitExact && metric.maxAbsErrorLsb == 1
    } else {
        metric.isBitExact
    }
    val statusColor = if (passed) VerifiedTeal else AccentRose

    Surface(
        color = SurfaceVariantDark,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = metric.testLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (isNegativeControl) {
                        if (passed) "正常検知" else "検知失敗"
                    } else {
                        if (passed) "100% PASS" else "FAIL"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = statusColor
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            MetricRow("ビット一致率", String.format("%.6f%% (%d / %d bits)", metric.bitMatchPercent, metric.matchingBits, metric.totalBits))
            MetricRow("最大誤差", "${metric.maxAbsErrorLsb} LSB")
            MetricRow("差分（Null残差）", metric.formattedNullResidual())
            MetricRow("相関係数 (Pearson r)", String.format("%.9f", metric.pearsonCorrelation))
            MetricRow("SHA-256 照合", if (metric.sha256Matched) "完全一致 (${metric.sourceSha256.take(16)}…)" else "不一致（改変を検知）")
        }
    }
}

@Composable
private fun MetricRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            modifier = Modifier.weight(0.42f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = Color.White,
            modifier = Modifier.weight(0.58f)
        )
    }
}
