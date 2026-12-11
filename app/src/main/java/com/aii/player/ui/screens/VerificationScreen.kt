package com.aii.player.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
                text = "検証",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
        }

        item {
            val valid = signalPath.isStrictPassthroughValid
            Surface(
                color = if (valid) VerifiedTeal.copy(alpha = 0.16f) else AccentRose.copy(alpha = 0.16f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = if (valid) Icons.Rounded.Verified else Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = if (valid) VerifiedTeal else AccentRose,
                        modifier = Modifier.size(26.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (valid) "PASS" else "FAIL",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (valid) VerifiedTeal else AccentRose
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "DSP:${signalPath.audioProcessorCount}  Gain:${String.format("%.4f", signalPath.playerVolumeGain)}  Speed:${String.format("%.2fx", signalPath.playbackSpeed)}",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        item {
            Surface(
                color = SurfaceDark,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    MetricRow("Decoder", signalPath.decoderName)
                    MetricRow("MIME", signalPath.inputMimeType)
                    MetricRow(
                        "Input",
                        if (signalPath.inputSampleRateHz > 0) {
                            "${signalPath.inputSampleRateHz} Hz / ${signalPath.inputChannelCount}ch"
                        } else {
                            "-"
                        }
                    )
                    MetricRow(
                        "AudioTrack",
                        if (signalPath.audioTrackSampleRateHz > 0) {
                            "${signalPath.audioTrackSampleRateHz} Hz / ${signalPath.audioTrackEncoding}"
                        } else {
                            "-"
                        }
                    )
                    MetricRow("Session", if (signalPath.audioSessionId != 0) "${signalPath.audioSessionId}" else "-")
                    MetricRow("Device", signalPath.outputDeviceName)
                    MetricRow(
                        "OS Rate",
                        if (signalPath.systemOutputSampleRateHz > 0) "${signalPath.systemOutputSampleRateHz} Hz" else "-"
                    )
                }
            }
        }

        item {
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
                } else {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("検証実行", fontWeight = FontWeight.Bold)
                }
            }
        }

        if (report != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    report.results.forEach { metric ->
                        VerificationMetricCard(metric = metric, isNegativeControl = false)
                    }
                    VerificationMetricCard(
                        metric = report.negativeControlResult,
                        isNegativeControl = true
                    )
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("A-II", report.toPlainTextReport()))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("コピー")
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
                    text = if (passed) "PASS" else "FAIL",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = statusColor
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            MetricRow("Bit Match", String.format("%.6f%%", metric.bitMatchPercent))
            MetricRow("Max Error", "${metric.maxAbsErrorLsb} LSB")
            MetricRow("Null", metric.formattedNullResidual())
            MetricRow("Pearson r", String.format("%.9f", metric.pearsonCorrelation))
            MetricRow("SHA-256", if (metric.sha256Matched) "MATCH" else "DIFF")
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
            modifier = Modifier.weight(0.35f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = Color.White,
            modifier = Modifier.weight(0.65f)
        )
    }
}
