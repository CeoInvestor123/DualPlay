// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.stream

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.stream.SessionReportStats
import com.hdrdualcontroller.app.ui.dpadTarget
import java.text.DateFormat
import java.util.Date

@Composable
fun SessionReportLoadingScreen(onClose: () -> Unit)
{
	Column(
		Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.safeDrawing),
		verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
		horizontalAlignment = Alignment.CenterHorizontally
	) {
		CircularProgressIndicator()
		Text("Preparing session report…")
		Button(onClick = onClose, modifier = Modifier.dpadTarget()) { Text("Close") }
	}
}

@Composable
fun SessionReportScreen(
	stats: SessionReportStats,
	onOpenLog: () -> Unit,
	onShare: () -> Unit,
	onClose: () -> Unit
)
{
	val television = com.hdrdualcontroller.app.ui.rememberTelevision()
	Column(
		Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal = if(television) 24.dp else 20.dp, vertical = if(television) 8.dp else 20.dp),
		verticalArrangement = Arrangement.spacedBy(if(television) 4.dp else 12.dp)
	) {
		Text(stats.consoleName, style = MaterialTheme.typography.headlineSmall)
		Text(DateFormat.getDateTimeInstance().format(Date(stats.startedAtMs)) + " · " + formatDuration(stats.durationMs),
			color = MaterialTheme.colorScheme.onSurfaceVariant)
		val overview: @Composable () -> Unit = {
		MetricTile("First frame (CSV estimate)", stats.timeToFirstFrameMs?.let { "$it ms" } ?: "n/a", SessionReportStats.Grade.NA)
		stats.backgroundPeriods.forEach { period ->
			Text(period, style = MaterialTheme.typography.bodyMedium)
		}
		stats.wifiNote?.let { note ->
			Text(note, style = MaterialTheme.typography.bodyMedium)
		}
		MetricTile("Avg FPS", fmt(stats.avgFps), stats.gradeFps(stats.avgFps))
		MetricTile(if(stats.releaseCadenceSamples != null) if(stats.startupCadenceSamples != null) "Steady 1% low release cadence" else "1% low release cadence" else "1% low (CSV FPS estimate)", fmt(stats.low1PctFps), stats.gradeFps(stats.low1PctFps, 50.0))
		if(stats.startupCadenceSamples != null) MetricTile("Startup 1% low (" + stats.startupCadenceSamples + " gaps)", fmt(stats.startupLow1PctFps), stats.gradeFps(stats.startupLow1PctFps, 50.0))
		MetricTile(if(stats.releaseCadenceSamples != null) "0.1% low release cadence" else "0.1% low (CSV FPS estimate)", fmt(stats.low01PctFps), stats.gradeFps(stats.low01PctFps, 40.0))
		stats.releaseCadenceSamples?.let { Text("Surface release samples: $it (histogram estimate, not display presentation)", style = MaterialTheme.typography.bodySmall) }
		MetricTile("Stutters", stats.stutters?.toString() ?: "n/a", stats.gradeLower(stats.stutters?.toDouble(), 3.0, 12.0))
		MetricTile("Frames skipped", stats.framesSkipped?.toString() ?: "n/a", stats.gradeLower(stats.framesSkipped?.toDouble(), 5.0, 30.0))
		}
		val details: @Composable () -> Unit = {
        MetricTile("Audio queue / output estimate", fmt(stats.audioDelayMs) + " / " + fmt(stats.audioOutputEstimateMs) + " ms",
            stats.gradeLower(stats.audioDelayMs, 35.0, 50.0))
        MetricTile("Audio combined estimate (excludes TV)", if(stats.audioDelayMs != null && stats.audioOutputEstimateMs != null)
            fmt(stats.audioDelayMs + stats.audioOutputEstimateMs) + " ms" else "n/a", SessionReportStats.Grade.NA)
		MetricTile("Sampled RTT avg / p99 / worst", listOf(fmt(stats.latencyAvgMs), fmt(stats.latencyP99Ms), fmt(stats.latencyWorstMs)).joinToString(" / ") + " ms",
			stats.gradeLower(stats.latencyAvgMs, 20.0, 40.0))
		MetricTile("Startup RTT", fmt(stats.startupRttMs) + " ms", stats.gradeLower(stats.startupRttMs, 15.0, 35.0))
        MetricTile("Raw ACK peak", fmt(stats.nativeAckPeakMs) + " ms", stats.gradeLower(stats.nativeAckPeakMs, 20.0, 40.0))
		MetricTile("Requested bitrate", stats.requestedBitrateKbps?.let { "$it kbps" + (stats.bitrateMode?.let { mode -> " ($mode)" } ?: "") } ?: "n/a", SessionReportStats.Grade.NA)
        MetricTile("Received bitrate (average)", fmt(stats.bitrateKbps) + " kbps", SessionReportStats.Grade.NA)
		MetricTile("Loss avg / peak", fmt(stats.lossAvgPct) + " / " + fmt(stats.lossPeakPct) + " %", stats.gradeLower(stats.lossAvgPct, 0.5, 2.0))
		MetricTile(if(stats.nativeDecodeSamples != null) "Decode weighted avg / worst steady p95" else "Decode CSV avg / max p95", fmt(stats.decodeAvgMs) + " / " + fmt(stats.decodeP95Ms) + " ms", stats.gradeLower(stats.decodeAvgMs, 8.0, 16.0))

        }
        val controllerDetails: @Composable () -> Unit = {
		MetricTile("Controller active-motion rate", fmt(stats.controllerActiveHz) + " Hz", SessionReportStats.Grade.NA)
		MetricTile("Measured MTU in / out", (stats.mtuIn?.toString() ?: "n/a") + " / " + (stats.mtuOut?.toString() ?: "n/a"), SessionReportStats.Grade.NA)
		MetricTile("Bluetooth HID GET_REPORT transaction avg / max", fmt(stats.bluetoothReadAvgMs) + " / " + fmt(stats.bluetoothReadMaxMs) + " ms",
			SessionReportStats.Grade.NA)
		Text("First 20 successful HID reads: device lookup, transport lock, Android request/callback and scheduling. Not hardware polling, button-to-app delay or network-send latency.", style = MaterialTheme.typography.bodySmall)
		MetricTile(
			if(stats.fsrTimingKind == "GPU") "FSR GPU time avg / max" else "FSR added time avg / max",
			if(stats.fsrGpuAvgMs == null) "off or n/a" else fmt(stats.fsrGpuAvgMs) + " / " + fmt(stats.fsrGpuMaxMs) + " ms" +
				(stats.fsrTimingKind?.let { " ($it)" } ?: ""),
			SessionReportStats.Grade.NA)
		MetricTile("Late packets decrypted / dropped by key window",
			(stats.lateKeyDecrypted?.toString() ?: "n/a") + " / " + (stats.lateKeyDropped?.toString() ?: "n/a"),
			SessionReportStats.Grade.NA)
		}
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            when {
                maxWidth >= 880.dp -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) { overview() }
                    Column(Modifier.weight(1f)) { details() }
                    Column(Modifier.weight(1f)) { controllerDetails() }
                }
                maxWidth >= 560.dp -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) { overview(); controllerDetails() }
                    Column(Modifier.weight(1f)) { details() }
                }
                else -> Column { overview(); details(); controllerDetails() }
            }
        }
		if(stats.networkLossPeriods.isNotEmpty()) {
			Text("Network loss", style = MaterialTheme.typography.titleMedium)
			stats.networkLossPeriods.take(24).forEach { period ->
				Text(period, modifier = Modifier.dpadTarget().padding(vertical = 4.dp))
			}
		}
		if(stats.stutterTimesMs.isNotEmpty()) {
			Text("Stutter gaps over 50 ms", style = MaterialTheme.typography.titleMedium)
			stats.stutterTimesMs.take(24).forEach { ms ->
				Text("+${ms} ms", modifier = Modifier.dpadTarget().padding(vertical = 4.dp))
			}
		}
		Text("Audio queue and output estimate are separate averages; output estimate excludes the app queue and external display/audio delay. Decode steady p95 is the worst native window with at least 60 frames, not a session percentile.", style = MaterialTheme.typography.bodySmall)
		Text("Controller Hz is Android active-motion sample timing, not hardware polling.", style = MaterialTheme.typography.bodySmall)
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			OutlinedButton(onClick = onOpenLog, modifier = Modifier.weight(1f).heightIn(min = 52.dp).dpadTarget()) { Text("Open log") }
			Button(onClick = onShare, modifier = Modifier.weight(1f).heightIn(min = 52.dp).dpadTarget()) { Text("Share report") }
			OutlinedButton(onClick = onClose, modifier = Modifier.weight(1f).heightIn(min = 52.dp).dpadTarget()) { Text("Close") }
		}
	}
}

@Composable
private fun MetricTile(label: String, value: String, grade: SessionReportStats.Grade)
{
	val color = when(grade) {
		SessionReportStats.Grade.GOOD -> Color(0xFF4ADE80)
		SessionReportStats.Grade.FAIR -> Color(0xFFFFC857)
		SessionReportStats.Grade.POOR -> Color(0xFFFF8A8A)
		SessionReportStats.Grade.NA -> MaterialTheme.colorScheme.onSurface
	}
	val compact = com.hdrdualcontroller.app.ui.rememberTelevision()
	Column(Modifier.fillMaxWidth().dpadTarget().then(if(compact) Modifier.focusable() else Modifier).padding(horizontal = 6.dp, vertical = if(compact) 3.dp else 10.dp)) {
		Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
		Text(value, style = if(compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge, color = color)
	}
}

private fun fmt(value: Double?) = value?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: "n/a"
private fun formatDuration(ms: Long): String {
	val s = (ms / 1000).coerceAtLeast(0)
	return "%d:%02d".format(s / 60, s % 60)
}
