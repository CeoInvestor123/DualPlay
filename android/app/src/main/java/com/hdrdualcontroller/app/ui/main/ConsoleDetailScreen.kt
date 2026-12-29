// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.stream.BitrateAuto
import com.hdrdualcontroller.app.stream.GamePresetStore
import com.hdrdualcontroller.app.stream.StreamModeBars
import com.hdrdualcontroller.app.stream.StreamModePreset
import com.hdrdualcontroller.app.stream.StreamModePresets
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.rememberTelevision

internal data class ConsoleDetailModel(
	val name: String,
	val online: Boolean,
	val model: String,
	val lanIp: String,
	val modeLine: String,
	val controllerName: String,
	val controllerLink: String,
	val controllerHz: String,
	val networkLine: String,
	val networkHint: String?,
	val displayLine: String,
	val games: List<RecentGame>,
	val demo: Boolean = false
)

@Composable
internal fun ConsoleDetailScreen(
	model: ConsoleDetailModel,
	onBack: () -> Unit,
	onPlayLocal: () -> Unit,
	onPlayAway: () -> Unit,
	onPlayGame: (RecentGame) -> Unit
)
{
	val context = LocalContext.current
	val tv = rememberTelevision()
	val store = remember { GamePresetStore(context) }
	var snapshot by remember { mutableStateOf(StreamModePresets.read(context)) }
	var defaultPreset by remember { mutableStateOf(store.defaultPreset) }
	var selectedGame by remember { mutableStateOf<String?>(null) }
	Column(
		Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
			.verticalScroll(rememberScrollState()).padding(if(tv) 28.dp else 16.dp),
		verticalArrangement = Arrangement.spacedBy(14.dp)
	) {
		if(model.demo) Text("DEMO console page · mock data, no PlayStation connected", color = MaterialTheme.colorScheme.primary)
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			androidx.compose.foundation.layout.Box(Modifier.width(52.dp).height(52.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
				Text(if(model.model.contains("PS5")) "5" else "4", style = MaterialTheme.typography.titleLarge)
			}
			Column(Modifier.weight(1f)) {
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(model.name, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
					androidx.compose.foundation.layout.Box(Modifier.width(12.dp).height(12.dp).background(if(model.online) Color(0xFF3DDC84) else Color(0xFF8A8A8A), CircleShape))
				}
				Text("${model.model} · ${model.lanIp}", color = MaterialTheme.colorScheme.onSurfaceVariant)
				Text(model.modeLine, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onBackground)
			}
		}
		if(tv) {
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				StatusChip("Controller", "${model.controllerName} · ${model.controllerLink} · ${model.controllerHz}", Modifier.weight(1f))
				StatusChip("Network", model.networkLine + (model.networkHint?.let { " · $it" } ?: ""), Modifier.weight(1f))
				StatusChip("Display", model.displayLine, Modifier.weight(1f))
			}
		} else {
			StatusChip("Controller", "${model.controllerName} · ${model.controllerLink} · ${model.controllerHz}", Modifier.fillMaxWidth())
			StatusChip("Network", model.networkLine + (model.networkHint?.let { " · $it" } ?: ""), Modifier.fillMaxWidth())
			StatusChip("Display", model.displayLine, Modifier.fillMaxWidth())
		}
		Text("Stream mode · ${StreamModePresets.label(snapshot)}", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
		val bars = StreamModePresets.bars(snapshot)
		StreamModePreset.entries.chunked(if(tv) 3 else 1).forEach { row ->
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				row.forEach { preset ->
					val selected = StreamModePresets.matching(snapshot) == preset
					Card(
						onClick = {
							StreamModePresets.apply(context, preset)
							store.defaultPreset = preset
							defaultPreset = preset
							selectedGame?.let { store.remember(it, preset) }
							snapshot = StreamModePresets.read(context)
						},
						modifier = Modifier.weight(1f).dpadTarget(RoundedCornerShape(18.dp)),
						colors = CardDefaults.cardColors(containerColor = if(selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
					) {
						Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
							Text(preset.title, style = MaterialTheme.typography.titleMedium)
							Text(preset.explanation, style = MaterialTheme.typography.bodySmall)
							Text("Best for: ${preset.bestFor}", style = MaterialTheme.typography.bodySmall)
							ModeBars(expectedBars(preset))
						}
					}
				}
			}
		}
		Text("Current bars · Response ${bars.response}/5 · Picture ${bars.picture}/5 · Motion ${bars.motion}/5", style = MaterialTheme.typography.bodySmall)
		Text("Jump back in", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
		if(model.games.isEmpty())
			Text("No recent games yet. Titles appear here only after PSN or the console reports them.", color = MaterialTheme.colorScheme.onSurfaceVariant)
		else
			Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				model.games.take(8).forEach { game ->
					val own = store.presetFor(game.key)
					Card(
						onClick = { selectedGame = game.key; onPlayGame(game) },
						modifier = Modifier.width(if(tv) 220.dp else 160.dp).dpadTarget(RoundedCornerShape(16.dp))
					) {
						Column(Modifier.padding(12.dp)) {
							Text(game.name, maxLines = 2)
							Text(own?.title ?: "Uses default", style = MaterialTheme.typography.bodySmall)
							if(game.image.isBlank()) Text("No artwork from PSN", style = MaterialTheme.typography.bodySmall)
						}
					}
				}
			}
		Text("For every game without its own settings", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground)
		Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			StreamModePreset.entries.forEach { preset ->
				OutlinedButton(onClick = {
					store.defaultPreset = preset
					defaultPreset = preset
					StreamModePresets.apply(context, preset)
					snapshot = StreamModePresets.read(context)
				}, modifier = Modifier.dpadTarget()) { Text(if(defaultPreset == preset) "${preset.title} · default" else preset.title) }
			}
		}
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Button(onClick = {
				store.applyForLaunch(context, selectedGame)
				onPlayLocal()
			}, modifier = Modifier.weight(1f).dpadTarget()) { Text("Play local") }
			OutlinedButton(onClick = {
				store.applyForLaunch(context, selectedGame)
				onPlayAway()
			}, modifier = Modifier.weight(1f).dpadTarget()) { Text("Play away") }
			OutlinedButton(onClick = onBack, modifier = Modifier.dpadTarget()) { Text("Back") }
		}
	}
}

@Composable
private fun StatusChip(title: String, body: String, modifier: Modifier)
{
	Card(modifier, shape = RoundedCornerShape(16.dp)) {
		Column(Modifier.padding(12.dp)) {
			Text(title, style = MaterialTheme.typography.labelLarge)
			Text(body, style = MaterialTheme.typography.bodySmall)
		}
	}
}

@Composable
private fun ModeBars(bars: StreamModeBars)
{
	Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
		Bar("Response", bars.response)
		Bar("Picture", bars.picture)
		Bar("Motion", bars.motion)
	}
}

@Composable
private fun Bar(label: String, value: Int)
{
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		Text(label, modifier = Modifier.width(72.dp), style = MaterialTheme.typography.labelSmall)
		repeat(5) { index ->
			androidx.compose.foundation.layout.Box(
				Modifier.width(16.dp).height(8.dp).background(
					if(index < value) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
					RoundedCornerShape(2.dp)))
		}
	}
}

private fun expectedBars(preset: StreamModePreset) = StreamModePresets.bars(
	when(preset) {
		StreamModePreset.TURBO -> com.hdrdualcontroller.app.stream.StreamModeSnapshot(Preferences.Resolution.RES_720P, Preferences.FPS.FPS_60, true, 2, false, 40, 12, false)
		StreamModePreset.COMPETITIVE -> com.hdrdualcontroller.app.stream.StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, true, 2, false, 40, 15, false)
		StreamModePreset.BALANCED -> com.hdrdualcontroller.app.stream.StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, true, 0, false, 20, 20, false)
		StreamModePreset.STORY -> com.hdrdualcontroller.app.stream.StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, false, 0, true, 60, 40, true)
		StreamModePreset.LOW_POWER -> com.hdrdualcontroller.app.stream.StreamModeSnapshot(Preferences.Resolution.RES_720P, Preferences.FPS.FPS_60, false, 0, false, 40, 30, false)
	}
)

internal fun liveConsoleDetail(context: Context, name: String, online: Boolean, ps5: Boolean, lanIp: String, controllerName: String, controllerLink: String, games: List<RecentGame>): ConsoleDetailModel
{
	val snapshot = StreamModePresets.read(context)
	val prefs = Preferences(context)
	val bitrate = prefs.bitrate?.let { "$it kbps" } ?: "Auto"
	val link = BitrateAuto.readLink(context)
	val wifi = link.transport.name == "WIFI"
	val band = link.freqMhz?.let { if(it >= 5000) "5 GHz" else if(it >= 2400) "2.4 GHz" else "$it MHz" }
	val signal = link.rssi?.let { "$it dBm" }
	val network = when {
		link.transport.name == "ETHERNET" -> "Ethernet"
		wifi -> listOfNotNull("Wi-Fi", band, signal).joinToString(" ")
		else -> link.transport.name.lowercase()
	}
	val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
	val hz = display?.refreshRate?.let { String.format(java.util.Locale.US, "%.0f Hz", it) } ?: "refresh unknown"
	val hdr = display?.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
	val hzMeasured = lastControllerHz(context)
	return ConsoleDetailModel(
		name = name,
		online = online,
		model = if(ps5) "PS5" else "PS4",
		lanIp = lanIp.ifBlank { "LAN IP unknown" },
		modeLine = StreamModePresets.modeLine(snapshot, bitrate, prefs.codec.value),
		controllerName = controllerName,
		controllerLink = controllerLink,
		controllerHz = hzMeasured ?: "active Hz not measured yet",
		networkLine = network,
		networkHint = if(wifi) "Ethernet is steadier" else null,
		displayLine = "$hz · HDR ${if(hdr) "on" else "off"}",
		games = games)
}

private fun lastControllerHz(context: Context): String?
{
	val log = com.hdrdualcontroller.app.common.LogManager(context).files.firstOrNull()?.file ?: return null
	val text = runCatching { log.readText() }.getOrNull() ?: return null
	val match = Regex("active[- ]motion[^\\n]*?(\\d+(?:\\.\\d+)?)\\s*Hz", RegexOption.IGNORE_CASE).findAll(text).lastOrNull()
		?: return null
	return "${match.groupValues[1]} Hz active-motion, last session, not hardware polling"
}
