// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.common.getDatabase
import com.hdrdualcontroller.app.stream.HomeAddressStore
import com.hdrdualcontroller.app.stream.NetworkCheck
import kotlinx.coroutines.flow.first
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.tvConfirm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ConnectionSettingsPane(addresses: List<String>, ps5: Boolean, demo: Boolean = false)
{
	val context = LocalContext.current
	val prefs = remember { Preferences(context) }
	val scope = rememberCoroutineScope()
	var checking by remember { mutableStateOf(false) }
	var result by remember { mutableStateOf(if(demo) "DEMO · not checked. A real check sends discovery probes and waits for the console reply." else "Not checked yet.") }
	var details by remember { mutableStateOf(emptyList<String>()) }
	var homeCap by remember { mutableStateOf(prefs.bitrateHomeCapKbps) }
	var localAutoCeiling by remember { mutableStateOf(prefs.localAutoCeilingKbps) }
	var awayCap by remember { mutableStateOf(prefs.bitrateAwayCapKbps) }
	var tryHome by remember { mutableStateOf(prefs.tryHomeFirst) }
    var takionV20 by remember { mutableStateOf(prefs.experimentalTakionV20) }
	var bitrate by remember { mutableStateOf(prefs.bitrate) }
	var bitrateAuto by remember { mutableStateOf(runCatching { prefs.bitrateAuto }.getOrDefault(0)) }
	var lastAutoRequest by remember { mutableStateOf(prefs.bitrateAutoLast) }
	var showBitrate by remember { mutableStateOf(false) }
	var showResetBandwidth by remember { mutableStateOf(false) }
	Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
		Card(Modifier.fillMaxWidth()) {
			Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
				Text("Network check", style = MaterialTheme.typography.titleMedium)
				Text("Checks that the console's replies reach First Sin on this network, including session and stream ports on 192.168.1.x and 192.168.4.x.", style = MaterialTheme.typography.bodySmall)
				Text(result)
				details.take(8).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
				Button(onClick = {
					if(demo || checking) return@Button
					checking = true
					scope.launch {
						val report = withContext(Dispatchers.IO) {
							val stored = runCatching {
								getDatabase(context).manualHostDao().getAll().first().map { it.host }
							}.getOrDefault(emptyList())
							val remembered = HomeAddressStore(context).let { store ->
								runCatching { getDatabase(context).registeredHostDao().getAll().first().mapNotNull { store.last(it.serverMac.toString()) } }.getOrDefault(emptyList())
							}
							NetworkCheck.check((addresses + stored + remembered).distinct(), ps5)
						}
						result = report.summary
						details = report.lines
						checking = false
					}
				}, enabled = !checking, modifier = Modifier.dpadTarget()) { Text(if(checking) "Checking…" else "Check again") }
			}
		}
		Text("Bitrate", style = MaterialTheme.typography.titleMedium)
		Text(
			bitrate?.let { "Manual $it kbps" }
				?: lastAutoRequest.takeIf { it > 0 }?.let { "Auto, last request $it kbps" }
				?: "Auto",
			style = MaterialTheme.typography.bodyMedium)
		Button(onClick = { bitrateAuto = runCatching { prefs.bitrateAuto }.getOrDefault(0); showBitrate = true }, modifier = Modifier.dpadTarget()) {
			Text("Auto bitrate")
		}
		Button(onClick = { showResetBandwidth = true }, modifier = Modifier.dpadTarget()) { Text("Reset learned bandwidth") }
		Text("Local Auto ceiling", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
		Text("Default 20 Mbps on local Wi-Fi. 30 or 40 Mbps is optional when the link stays stable.", style = MaterialTheme.typography.bodySmall)
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			listOf(20000, 30000, 40000).forEach { kbps ->
				Button(onClick = {
					localAutoCeiling = kbps
					prefs.localAutoCeilingKbps = kbps
				}, modifier = Modifier.tvConfirm { localAutoCeiling = kbps; prefs.localAutoCeilingKbps = kbps }.dpadTarget()) {
					Text(if(localAutoCeiling == kbps) "${kbps / 1000} Mbps selected" else "${kbps / 1000} Mbps")
				}
			}
		}
		if(bitrate != null) {
			SettingSlider("Manual Home bitrate maximum", "Manual mode only; Auto uses network evidence.", homeCap, 2000f..100000f) {
				homeCap = it; prefs.bitrateHomeCapKbps = it
			}
			SettingSlider("Manual Away bitrate maximum", "Manual mode only; keep below console upload speed.", awayCap, 2000f..50000f) {
				awayCap = it; prefs.bitrateAwayCapKbps = it
			}
		}
        ToggleRow("Takion V20 (experimental, PS5)", "Offer V20 and V12; the console chooses. Off keeps the legacy protocol. Reconnect after changing; turn off if the upgraded stream fails.", takionV20) {
            takionV20 = it
            prefs.experimentalTakionV20 = it
        }
		ToggleRow("Try home first", "When the console is not found locally, try its last home address before going over the internet.", tryHome) {
			tryHome = it
			prefs.tryHomeFirst = it
		}
	}
	if(showBitrate)
		BitrateDialog(bitrate, bitrateAuto, { showBitrate = false }) {
			prefs.bitrate = it
			bitrate = prefs.bitrate
		}
	if(showResetBandwidth)
		androidx.compose.material3.AlertDialog(
			onDismissRequest = { showResetBandwidth = false },
			title = { Text("Reset learned bandwidth") },
			text = { Text("Clears the last Auto bitrate request so the next session starts from the default.") },
			confirmButton = {
				androidx.compose.material3.TextButton(onClick = {
					com.hdrdualcontroller.app.stream.BitrateAuto.resetLearned(context)
					lastAutoRequest = prefs.bitrateAutoLast
					showResetBandwidth = false
				}, modifier = Modifier.dpadTarget()) { Text("Reset") }
			},
			dismissButton = { androidx.compose.material3.TextButton(onClick = { showResetBandwidth = false }, modifier = Modifier.dpadTarget()) { Text("Cancel") } })
}

@Composable
internal fun ExpertBitrateSettings() {
	val context = LocalContext.current
	val prefs = remember { Preferences(context) }
	var enabled by remember { mutableStateOf(prefs.expertBitrateControls) }
	var home by remember { mutableStateOf(prefs.bitrateHomeCapKbps) }
	var away by remember { mutableStateOf(prefs.bitrateAwayCapKbps) }
	var minimumOn by remember { mutableStateOf(prefs.minimumBitrateEnabled) }
	var minimum by remember { mutableStateOf(prefs.minimumBitrateKbps) }
	var hold by remember { mutableStateOf(prefs.holdBitrate) }
	Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
		ToggleRow("Expert Auto bitrate overrides", "Off by default. Enable only for controlled experiments.", enabled) {
			enabled = it; prefs.expertBitrateControls = it
		}
		if(enabled) {
			SettingSlider("Home Auto ceiling", "Optional limit.", home, 2000f..100000f) { home = it; prefs.bitrateHomeCapKbps = it }
			SettingSlider("Away Auto ceiling", "Optional limit; respect upload capacity.", away, 2000f..50000f) { away = it; prefs.bitrateAwayCapKbps = it }
			ToggleRow("Minimum bitrate", "A floor can cause stutter if the path cannot carry it.", minimumOn) { minimumOn = it; prefs.minimumBitrateEnabled = it }
			if(minimumOn) SettingSlider("Minimum bitrate", "Used only while the floor is enabled.", minimum, 2000f..20000f) { minimum = it; prefs.minimumBitrateKbps = it }
			ToggleRow("Hold bitrate", "Experimental. May overload a weaker link.", hold) { hold = it; prefs.holdBitrate = it }
		}
	}
}

@Composable
private fun SettingSlider(title: String, explanation: String, value: Int, range: ClosedFloatingPointRange<Float>, onChange: (Int) -> Unit)
{
	Column(Modifier.fillMaxWidth()) {
		Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
		Text(explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
		Text("${value / 1000} Mbps", color = MaterialTheme.colorScheme.onBackground)
		if(!com.hdrdualcontroller.app.ui.rememberTelevision()) {
			Slider(value = value.toFloat(), onValueChange = { onChange(it.toInt()) }, valueRange = range, modifier = Modifier.fillMaxWidth())
		} else Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
			val down = { onChange((value - 1000).coerceAtLeast(range.start.toInt())) }
			val up = { onChange((value + 1000).coerceAtMost(range.endInclusive.toInt())) }
			Button(onClick = down, enabled = value > range.start, modifier = Modifier.dpadTarget().tvConfirm(value > range.start, down)) { Text("− 1 Mbps") }
			Button(onClick = up, enabled = value < range.endInclusive, modifier = Modifier.dpadTarget().tvConfirm(value < range.endInclusive, up)) { Text("+ 1 Mbps") }
		}
	}
}

@Composable
private fun ToggleRow(title: String, explanation: String, checked: Boolean, onChange: (Boolean) -> Unit)
{
	Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
		Column(Modifier.weight(1f)) {
			Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
			Text(explanation, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
		}
		Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.dpadTarget().tvConfirm { onChange(!checked) })
	}
}
