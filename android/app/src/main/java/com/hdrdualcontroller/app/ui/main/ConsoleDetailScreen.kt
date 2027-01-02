// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.dualsense.liveControllerTiming
import com.hdrdualcontroller.app.stream.BitrateAuto
import com.hdrdualcontroller.app.stream.ControllerHzLabel
import com.hdrdualcontroller.app.stream.GamePresetStore
import com.hdrdualcontroller.app.stream.StreamModeBars
import com.hdrdualcontroller.app.stream.StreamModePreset
import com.hdrdualcontroller.app.stream.StreamModePresets
import com.hdrdualcontroller.app.stream.StreamModeSnapshot
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.rememberTelevision
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
	var defaultPreset by remember { mutableStateOf(if(store.hasDefault) store.defaultPreset else null) }
	var selectedGame by remember { mutableStateOf<String?>(null) }
	var controllerHz by remember { mutableStateOf(model.controllerHz) }
	val ink = MaterialTheme.colorScheme.onBackground
	val muted = MaterialTheme.colorScheme.onSurfaceVariant
	LaunchedEffect(model.demo, model.controllerName) {
		if(model.demo) return@LaunchedEffect
		while(true) {
			controllerHz = measuredControllerHz(context, model.controllerLink != "not connected")
			delay(1000)
		}
	}
	val prefs = remember { Preferences(context) }
	val bitrate = prefs.bitrate?.let { "$it kbps" } ?: "Auto"
	val modeLine = if(model.demo) model.modeLine else StreamModePresets.modeLine(snapshot, bitrate, prefs.codec.value)
	Column(
		Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
			.verticalScroll(rememberScrollState()).padding(if(tv) 28.dp else 16.dp),
		verticalArrangement = Arrangement.spacedBy(14.dp)
	) {
		if(model.demo) Text("DEMO console page · mock data, no PlayStation connected", color = MaterialTheme.colorScheme.primary)
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Box(Modifier.width(52.dp).height(52.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
				Text(if(model.model.contains("PS5")) "5" else "4", style = MaterialTheme.typography.titleLarge, color = ink)
			}
			Column(Modifier.weight(1f)) {
				Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(model.name, style = MaterialTheme.typography.headlineSmall, color = ink)
					Box(Modifier.width(12.dp).height(12.dp).background(if(model.online) Color(0xFF3DDC84) else Color(0xFF8A8A8A), CircleShape))
				}
				Text("${model.model} · ${model.lanIp}", color = muted)
				Text(modeLine, style = MaterialTheme.typography.bodyMedium, color = ink)
			}
		}
		if(tv) {
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				StatusChip("Controller", "${model.controllerName} · ${linkLabel(model.controllerLink)} · $controllerHz", Modifier.weight(1f))
				StatusChip("Network", model.networkLine + (model.networkHint?.let { " · $it" } ?: ""), Modifier.weight(1f))
				StatusChip("Display", model.displayLine, Modifier.weight(1f))
			}
		} else {
			StatusChip("Controller", "${model.controllerName} · ${linkLabel(model.controllerLink)} · $controllerHz", Modifier.fillMaxWidth())
			StatusChip("Network", model.networkLine + (model.networkHint?.let { " · $it" } ?: ""), Modifier.fillMaxWidth())
			StatusChip("Display", model.displayLine, Modifier.fillMaxWidth())
		}
		Text("Stream mode · ${StreamModePresets.label(snapshot)}", style = MaterialTheme.typography.titleMedium, color = ink)
		val bars = StreamModePresets.bars(snapshot)
		StreamModePreset.entries.chunked(if(tv) 3 else 1).forEach { row ->
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				row.forEach { preset ->
					val selected = StreamModePresets.matching(snapshot) == preset
					Card(
						onClick = {
							StreamModePresets.apply(context, preset)
							selectedGame?.let { store.remember(it, preset) }
							snapshot = StreamModePresets.read(context)
						},
						modifier = Modifier.weight(1f).dpadTarget(RoundedCornerShape(18.dp)),
						colors = CardDefaults.cardColors(containerColor = if(selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
					) {
						Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
							Text(preset.title, style = MaterialTheme.typography.titleMedium, color = ink)
							Text(preset.explanation, style = MaterialTheme.typography.bodySmall, color = ink)
							Text("Best for: ${preset.bestFor}", style = MaterialTheme.typography.bodySmall, color = muted)
							ModeBars(presetBars(preset))
						}
					}
				}
			}
		}
		Text("Current bars · Response ${bars.response}/5 · Picture ${bars.picture}/5 · Motion ${bars.motion}/5", style = MaterialTheme.typography.bodySmall, color = ink)
		Text("Jump back in", style = MaterialTheme.typography.titleMedium, color = ink)
		if(model.games.isEmpty())
			Text("No recent games yet. Titles appear here only after PSN or the console reports them.", color = muted)
		else
			Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				model.games.take(8).forEach { game ->
					val own = store.presetFor(game.key)
					val chosen = selectedGame == game.key
					Card(
						onClick = {
							selectedGame = game.key
							val preset = own ?: defaultPreset
							if(preset != null) StreamModePresets.apply(context, preset)
							snapshot = StreamModePresets.read(context)
						},
						modifier = Modifier.width(if(tv) 220.dp else 160.dp).dpadTarget(RoundedCornerShape(16.dp)),
						colors = CardDefaults.cardColors(containerColor = if(chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer)
					) {
						Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
							GameArt(game)
							Text(game.name, maxLines = 2, color = ink)
							Text(own?.title ?: if(defaultPreset != null) "Uses default" else "Uses current settings", style = MaterialTheme.typography.bodySmall, color = muted)
							if(chosen)
								Button(onClick = { onPlayGame(game) }, modifier = Modifier.dpadTarget()) { Text("Play") }
						}
					}
				}
			}
		Text("For every game without its own settings", style = MaterialTheme.typography.titleSmall, color = ink)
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
private fun GameArt(game: RecentGame)
{
	val context = LocalContext.current
	val art by produceState<android.graphics.Bitmap?>(null, game.image) {
		value = null
		if(game.image.isNotBlank())
			value = withContext(Dispatchers.IO) { CoverArtCache.get(context, game.image) }
	}
	val cover = art
	if(cover != null)
		Image(cover.asImageBitmap(), game.name, Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
	else
		Text(if(game.image.isBlank()) "No artwork from PSN" else "Artwork unavailable", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun StatusChip(title: String, body: String, modifier: Modifier)
{
	Card(modifier, shape = RoundedCornerShape(16.dp)) {
		Column(Modifier.padding(12.dp)) {
			Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
			Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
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
		Text(label, modifier = Modifier.width(72.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
		repeat(5) { index ->
			Box(
				Modifier.width(16.dp).height(8.dp).background(
					if(index < value) Color(0xFFE8E4FF) else Color(0xFF3A3D52),
					RoundedCornerShape(2.dp)))
		}
	}
}

private fun presetBars(preset: StreamModePreset) = StreamModePresets.bars(
	when(preset) {
		StreamModePreset.TURBO -> StreamModeSnapshot(Preferences.Resolution.RES_720P, Preferences.FPS.FPS_60, true, 2, false, 40, 12, false)
		StreamModePreset.COMPETITIVE -> StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, true, 2, false, 40, 15, false)
		StreamModePreset.BALANCED -> StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, true, 0, false, 20, 20, false)
		StreamModePreset.STORY -> StreamModeSnapshot(Preferences.Resolution.RES_1080P, Preferences.FPS.FPS_60, false, 0, true, 60, 40, true)
		StreamModePreset.LOW_POWER -> StreamModeSnapshot(Preferences.Resolution.RES_720P, Preferences.FPS.FPS_60, false, 0, false, 40, 30, false)
	}
)

private fun linkLabel(link: String) = when(link) {
	"Bluetooth" -> "Wireless"
	"USB" -> "USB"
	else -> link
}

internal fun liveConsoleDetail(context: Context, name: String, online: Boolean, ps5: Boolean, lanIp: String, controllerName: String, controllerLink: String, games: List<RecentGame>, hardwareModel: String = if(ps5) "PS5" else "PS4"): ConsoleDetailModel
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
	return ConsoleDetailModel(
		name = name,
		online = online,
		model = hardwareModel,
		lanIp = lanIp.ifBlank { "LAN IP unknown" },
		modeLine = StreamModePresets.modeLine(snapshot, bitrate, prefs.codec.value),
		controllerName = controllerName,
		controllerLink = controllerLink,
		controllerHz = measuredControllerHz(context, controllerLink != "not connected"),
		networkLine = network,
		networkHint = if(wifi) "Ethernet is steadier" else null,
		displayLine = "$hz · ${hdrLabel(display)}",
		games = games)
}

private fun hdrLabel(display: Display?): String
{
	if(display == null) return "HDR unknown"
	if(Build.VERSION.SDK_INT >= 34) return if(display.isHdr) "HDR on" else "HDR off"
	val capable = display.hdrCapabilities?.supportedHdrTypes?.isNotEmpty() == true
	return if(capable) "HDR capable, current mode unknown" else "HDR off"
}

private fun measuredControllerHz(context: Context, connected: Boolean): String
{
	val now = android.os.SystemClock.uptimeMillis() * 1_000_000L
	val rate = liveControllerTiming.snapshot(now).activeRateHz
	val live = ControllerHzLabel.live(rate, connected)
	if(live != null && rate != null) {
		context.getSharedPreferences("controller_hz", Context.MODE_PRIVATE).edit().putFloat("last", rate.toFloat()).apply()
		return live
	}
	val saved = context.getSharedPreferences("controller_hz", Context.MODE_PRIVATE).getFloat("last", -1f)
	if(saved > 0f)
		return String.format(java.util.Locale.US, "%.0f Hz Android active-motion, last measured, not hardware polling", saved)
	val diag = java.io.File(context.cacheDir, "export_settings/controller-diagnostics.txt")
	val fromDiag = diag.takeIf { it.isFile }?.let { ControllerHzLabel.fromDiagnostics(runCatching { it.readText() }.getOrDefault("")) }
	return fromDiag ?: "active Hz not measured yet"
}
