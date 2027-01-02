// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import com.hdrdualcontroller.app.ui.tvActivate
import com.hdrdualcontroller.app.ui.tvConfirm
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.hdrdualcontroller.app.ui.dpadTarget
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.hdrdualcontroller.app.dualsense.liveControllerTiming
import kotlinx.coroutines.delay
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.stream.MetricHealth
import com.hdrdualcontroller.app.ui.color
import com.hdrdualcontroller.app.dualsense.DualSenseCardMonitor

/** Height of the card, used to keep the console list and the Add button clear of it. */
val DualSenseCardHeight = 112.dp

/** NIXANI: DualSense card. Keeps a [DualSenseCardMonitor] running while the main screen is started. */
@Composable
fun rememberDualSenseCardState(): DualSenseCardMonitor.State
{
	val context = LocalContext.current
	var state by remember { mutableStateOf(DualSenseCardMonitor.State()) }
	val monitor = remember { DualSenseCardMonitor(context) { state = it } }
	LifecycleStartEffect(monitor) {
		monitor.start()
		onStopOrDispose { monitor.stop() }
	}
	DisposableEffect(monitor) { onDispose { monitor.close() } }
	return state
}

/**
 * NIXANI: DualSense status card ported from the Senshi main screen: rounded dark card with the PlayStation-symbols
 * pattern, white DualSense image, title and jack status, headphone icon in a circle and the battery ring.
 */
@Composable
fun DualSenseStatusCard(state: DualSenseCardMonitor.State, modifier: Modifier = Modifier, onOpenDiagnostics: (() -> Unit)? = null, liveArtwork: Boolean = false, interactive: Boolean = true,
    controls: (@Composable androidx.compose.foundation.layout.RowScope.() -> Unit)? = null,
    headsetModifier: Modifier = Modifier)
{
	val appearanceContext = LocalContext.current
	val tv = com.hdrdualcontroller.app.ui.rememberTelevision()
    var colorway by remember(appearanceContext, state.edge) {
        mutableStateOf(com.hdrdualcontroller.app.dualsense.ControllerAppearance.get(appearanceContext, state.edge))
    }
    val liveDevice = remember(state.connected, state.edge, state.name) {
        android.view.InputDevice.getDeviceIds().toList().mapNotNull { android.view.InputDevice.getDevice(it) }.firstOrNull {
            it.vendorId == 0x054c && it.productId == (if(state.edge) 0x0df2 else 0x0ce6)
        }
    }
    val liveProduct = liveDevice?.productId ?: if(state.edge) 0x0df2 else 0x0ce6
    val liveShellKey = com.hdrdualcontroller.app.ui.settings.ControllerShellStore.key(liveDevice?.descriptor, liveDevice?.name ?: state.name, liveProduct)
    var liveShell by remember(liveShellKey) {
        mutableStateOf(com.hdrdualcontroller.app.ui.settings.ControllerShellStore.get(appearanceContext, liveShellKey, liveProduct, state.edge))
    }
    DisposableEffect(liveShellKey) {
        val store = appearanceContext.getSharedPreferences(com.hdrdualcontroller.app.ui.settings.ControllerShellStore.PREFS, 0)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if(key == liveShellKey) liveShell = com.hdrdualcontroller.app.ui.settings.ControllerShellStore.get(appearanceContext, liveShellKey, liveProduct, state.edge)
        }
        store.registerOnSharedPreferenceChangeListener(listener)
        onDispose { store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var diagnosticsOpen by remember { mutableStateOf(false) }
	if(diagnosticsOpen) {
        AlertDialog(onDismissRequest = { diagnosticsOpen = false; colorway = com.hdrdualcontroller.app.dualsense.ControllerAppearance.get(appearanceContext, state.edge) },
            title = { Text(stringResource(R.string.first_sin_controller_details)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                DualSenseDiagnosticsContent(state, requestInitialFocus = com.hdrdualcontroller.app.ui.rememberTelevision())
            } },
            confirmButton = { TextButton(onClick = {
                diagnosticsOpen = false
                colorway = com.hdrdualcontroller.app.dualsense.ControllerAppearance.get(appearanceContext, state.edge)
            }, modifier = Modifier.dpadTarget()) { Text(stringResource(android.R.string.ok)) } })

	}
	val subtitle = when
	{
		!state.connected -> stringResource(R.string.dualsense_card_not_connected)
		state.headphonesPlugged == true -> stringResource(R.string.dualsense_card_headphones_connected)
		state.headphonesPlugged == false -> stringResource(R.string.dualsense_card_jack_unplugged)
		state.charging -> stringResource(R.string.dualsense_card_charging)
		else -> stringResource(R.string.dualsense_card_connected)
	}
	val shape = RoundedCornerShape(26.dp)
	var cardFocused by remember { mutableStateOf(false) }
	Box(
		modifier = modifier
			.clip(shape)
			.onFocusChanged { cardFocused = it.hasFocus }
			.background(Color(0xF218181F))
			.border(if(cardFocused) 3.dp else 1.dp, if(cardFocused) Color(0xFFE8C547) else Color(0x667C5DBA), shape)
            .then(if(interactive) Modifier.tvActivate { if(onOpenDiagnostics != null) onOpenDiagnostics() else diagnosticsOpen = true }.dpadTarget(shape) else Modifier)
	) {
		if(!tv) {
			Canvas(Modifier.matchParentSize()) {
				drawRect(
					Brush.radialGradient(
						colors = listOf(
							Color.White.copy(alpha = if(state.connected) 0.16f else 0.06f),
							Color.White.copy(alpha = if(state.connected) 0.05f else 0.02f),
							Color.Transparent),
						center = Offset(size.width * 0.16f, size.height * 0.54f),
						radius = size.width * 0.38f))
			}
			Image(
				painter = painterResource(R.drawable.controller_status_pattern_symbols),
				contentDescription = null,
				contentScale = ContentScale.Crop,
				modifier = Modifier.matchParentSize().alpha(0.42f))
		}
		Row(
			modifier = Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp),
			verticalAlignment = Alignment.CenterVertically,
			horizontalArrangement = Arrangement.spacedBy(6.dp)
		) {
			Image(
				painter = painterResource(when {
                    liveArtwork && state.edge && liveShell == com.hdrdualcontroller.app.ui.settings.ControllerShellStore.BLACK -> R.drawable.dualsense_edge_front_black
                    liveArtwork && state.edge -> R.drawable.dualsense_edge_front_white
                    liveArtwork && liveShell == com.hdrdualcontroller.app.ui.settings.ControllerShellStore.BLACK -> R.drawable.dualsense_standard_front_black
                    liveArtwork -> R.drawable.dualsense_standard_front_white
                    state.edge && colorway == com.hdrdualcontroller.app.dualsense.ControllerAppearance.Colorway.MIDNIGHT_BLACK -> R.drawable.dualsense_edge_front_black
                    state.edge -> R.drawable.dualsense_edge_front_white
                    colorway == com.hdrdualcontroller.app.dualsense.ControllerAppearance.Colorway.MIDNIGHT_BLACK -> R.drawable.dualsense_standard_front_black
                    else -> R.drawable.dualsense_standard_front_white
                }),
				contentDescription = stringResource(R.string.dualsense_card_icon_description),
                colorFilter = if(state.edge && (if(liveArtwork) liveShell == com.hdrdualcontroller.app.ui.settings.ControllerShellStore.BLACK else colorway == com.hdrdualcontroller.app.dualsense.ControllerAppearance.Colorway.MIDNIGHT_BLACK))
                    androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToScale(0.67f, 0.67f, 0.67f, 1f) }) else null,
				contentScale = ContentScale.Fit,
				modifier = Modifier.width(if(tv || liveArtwork) (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * .10f).coerceIn(52f, 96f).dp else 68.dp).fillMaxHeight(0.74f).alpha(if(state.connected) 1f else 0.62f))
			// Keep long status text (e.g. "Headphones connected", Spanish strings) from running into the headphone circle.
			Column((if(controls != null) Modifier.widthIn(max = 156.dp) else Modifier.weight(1f)).padding(end = 6.dp), verticalArrangement = Arrangement.Center) {
				Text(stringResource(if(state.connected && state.edge) R.string.dualsense_edge_card_title else R.string.dualsense_card_title), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
				Text(if(state.connected) "${state.transport} · $subtitle" else subtitle, color = Color(0xDFFFFFFF), fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
			}
			if(controls != null) {
                controls()
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    HeadphoneCircle(if(state.connected) state.headphonesPlugged else null, state.connected, headsetModifier)
                    BatteryRing(if(state.connected) state.batteryPercent else null, state.connected && state.charging, state.connected)
                }
            } else {
                HeadphoneCircle(plugged = if(state.connected) state.headphonesPlugged else null, enabled = state.connected)
                BatteryRing(percent = if(state.connected) state.batteryPercent else null, charging = state.connected && state.charging, enabled = state.connected)
            }
		}
	}
}

/** Home owns the live preview only while explicitly expanded; TV opens the widescreen mapping screen. */
@Composable
fun HomeLiveControllerCard(state: DualSenseCardMonitor.State, onOpenMapping: () -> Unit, onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier, logFocus: FocusRequester? = null, liveFocus: FocusRequester? = null, diagnosticFocus: FocusRequester? = null, connectionFocus: FocusRequester? = null, singleRow: Boolean = false) {
    val tv = com.hdrdualcontroller.app.ui.rememberTelevision()
    var expanded by remember { mutableStateOf(false) }
    var diagnostics by remember { mutableStateOf(false) }
    var inputRateTest by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = expanded) { expanded = false }
    val shape = RoundedCornerShape(18.dp)
    val headsetFocus = remember { FocusRequester() }
    val openLive: () -> Unit = { if(tv || singleRow) onOpenMapping() else expanded = !expanded }
    val openDiagnostics: () -> Unit = { diagnostics = true }
    val actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        OutlinedButton(onClick = openLive, modifier = Modifier.fillMaxWidth().height(48.dp)
            .then(if(liveFocus != null) Modifier.focusRequester(liveFocus).focusProperties {
                left = logFocus ?: FocusRequester.Default
                right = diagnosticFocus ?: FocusRequester.Default
                down = connectionFocus ?: FocusRequester.Default
            } else Modifier).tvConfirm(onClick = openLive).dpadTarget(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) {
            Text(if(expanded && !tv) "Hide live controls" else "Live controls", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
        OutlinedButton(onClick = openDiagnostics, modifier = Modifier.fillMaxWidth().height(48.dp)
            .then(if(diagnosticFocus != null) Modifier.focusRequester(diagnosticFocus).focusProperties {
                left = liveFocus ?: FocusRequester.Default
                right = headsetFocus
                down = connectionFocus ?: FocusRequester.Default
            } else Modifier).tvConfirm(onClick = openDiagnostics).dpadTarget(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp)) {
            Text("Diagnostics", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if(tv || singleRow) {
            DualSenseStatusCard(state, Modifier.fillMaxWidth().height(86.dp), liveArtwork = true, interactive = false,
                controls = actions, headsetModifier = Modifier.focusRequester(headsetFocus).focusProperties {
                    left = diagnosticFocus ?: FocusRequester.Default
                    down = connectionFocus ?: FocusRequester.Default
                }.tvActivate { openDiagnostics() }.dpadTarget(CircleShape))
        } else {
            DualSenseStatusCard(state, Modifier.fillMaxWidth().height(DualSenseCardHeight),
                onOpenDiagnostics = { expanded = !expanded }, liveArtwork = true, interactive = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), content = actions)
        }
        if(expanded && !tv) {
            com.hdrdualcontroller.app.ui.settings.HomeLiveMappingPanel()
            OutlinedButton(onClick = onOpenMapping, modifier = Modifier.fillMaxWidth().dpadTarget()) { Text("Full mapping & sensitivity") }
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth().dpadTarget()) { Text("Controller settings") }
        }
    }
    if(diagnostics) {
        AlertDialog(onDismissRequest = { diagnostics = false },
            title = { Text("Controller diagnostics") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                DualSenseDiagnosticsContent(state, requestInitialFocus = tv)
                TextButton(onClick = { diagnostics = false; inputRateTest = true }, modifier = Modifier.dpadTarget()) { Text("Input rate test · 10 s") }
            } },
            confirmButton = { TextButton(onClick = { diagnostics = false }, modifier = Modifier.tvConfirm { diagnostics = false }.dpadTarget()) { Text("Close") } })
    }
    if(inputRateTest) InputRateTestDialog(state.transport) { inputRateTest = false }
}

/** Shared controller details; in-game callers keep the existing activity window and scroll parent. */
@Composable
fun DualSenseDiagnosticsContent(state: DualSenseCardMonitor.State, requestInitialFocus: Boolean = false) {
    val appearanceContext = LocalContext.current
    var colorway by remember(appearanceContext, state.edge) {
        mutableStateOf(com.hdrdualcontroller.app.dualsense.ControllerAppearance.get(appearanceContext, state.edge))
    }
        var timing by remember { mutableStateOf(liveControllerTiming.snapshot(android.os.SystemClock.uptimeMillis() * 1_000_000L)) }
        var submissionRate by remember { mutableStateOf(com.hdrdualcontroller.app.dualsense.ControllerSubmissionRate.perSecond(android.os.SystemClock.uptimeMillis())) }
        var dispatchLatency by remember { mutableStateOf(com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.averageMs()) }
        LaunchedEffect(Unit) {
            while(true) {
                submissionRate = com.hdrdualcontroller.app.dualsense.ControllerSubmissionRate.perSecond(android.os.SystemClock.uptimeMillis())
                dispatchLatency = com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.averageMs()
                timing = liveControllerTiming.snapshot(android.os.SystemClock.uptimeMillis() * 1_000_000L)
                delay(1000)
            }
        }
    val count = if(state.connected) timing.samples else 0
    val sticksMoving = com.hdrdualcontroller.app.dualsense.ControllerStickMotion.activeRecently()
    val rateRating = MetricHealth.controllerRate(timing.activeRateHz, count, state.transport, state.edge, sticksMoving)
    val gapRating = MetricHealth.gap(timing.maxIntervalMs, timing.rateHz, count)
    val jitterRating = MetricHealth.jitter(timing.jitterMs, timing.rateHz, count)
    val dispatchRating = MetricHealth.lower(dispatchLatency?.takeIf { state.connected }, 2.0, 5.0)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
				Text("Device: " + (if(!state.connected) "Not connected" else if(state.edge) "DualSense Edge" else state.name ?: "DualSense"),
					modifier = Modifier)
				Text("Connection: " + (if(state.connected) state.transport else "Not connected"),
					modifier = Modifier)
				val batteryHealth = MetricHealth.battery(state.batteryPercent.takeIf { state.connected })
				Text("Battery: " + (state.batteryPercent?.let { "$it%" } ?: "Unavailable") +
					(if(state.connected && state.charging) " · Charging" else "") +
					" · " + batteryHealth.label(), color = batteryHealth.color(),
					modifier = Modifier)
				val batterySource = when(state.source) {
					DualSenseCardMonitor.Source.BT_REPORT -> "Bluetooth HID estimate (10% bucket midpoint)"
                    DualSenseCardMonitor.Source.USB_REPORT -> "USB HID estimate (10% bucket midpoint)"
					DualSenseCardMonitor.Source.ANDROID_BATTERY -> "Android controller battery estimate"
					DualSenseCardMonitor.Source.NONE -> "Unavailable"
				}
				Text("Battery source: $batterySource", style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
				val headsetHealth = when {
					!state.connected || state.headphonesPlugged == null -> MetricHealth.UNKNOWN
					state.headphonesPlugged == true -> MetricHealth.GOOD
					else -> MetricHealth.FAIR
				}
				Text("Headset: " + (state.headphonesPlugged?.let { if(it) "Connected" else "Disconnected" } ?: "Unknown") +
					" · " + headsetHealth.label(), color = headsetHealth.color(),
					modifier = Modifier)
				Text("Controller appearance: " + if(colorway == com.hdrdualcontroller.app.dualsense.ControllerAppearance.Colorway.WHITE) "Original White" else "Midnight Black",
					modifier = Modifier)
                val appearanceFocus = remember { androidx.compose.ui.focus.FocusRequester() }
                LaunchedEffect(requestInitialFocus) {
                    if(requestInitialFocus) {
                        kotlinx.coroutines.delay(40)
                        runCatching { appearanceFocus.requestFocus() }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.hdrdualcontroller.app.dualsense.ControllerAppearance.Colorway.values().forEachIndexed { index, choice ->
                        androidx.compose.material3.FilterChip(
                            selected = colorway == choice,
                            onClick = {
                                com.hdrdualcontroller.app.dualsense.ControllerAppearance.set(appearanceContext, state.edge, choice)
                                colorway = choice
                            },
                            label = { Text(if(choice == com.hdrdualcontroller.app.dualsense.ControllerAppearance.Colorway.WHITE) "White" else "Black") },
                            modifier = Modifier
                                .then(if(index == 0) Modifier.focusRequester(appearanceFocus) else Modifier)
                                .dpadTarget())
                    }
                }
                val hid = com.hdrdualcontroller.app.dualsense.liveHidResponseTiming.snapshot(android.os.SystemClock.elapsedRealtimeNanos())
                Text("Hardware HID polling rate: Unavailable")
                Text("HID GET_REPORT response rate: " + (hid.rateHz?.takeIf { state.connected }?.let { String.format(java.util.Locale.US, "%.1f Hz", it) } ?: "Unavailable"))
                Text("HID response jitter: " + (hid.jitterMs?.takeIf { state.connected }?.let { String.format(java.util.Locale.US, "%.2f ms", it) } ?: "Unavailable"))
                Text("Android sample rate (window): " + (timing.rateHz?.takeIf { state.connected }?.let { String.format(java.util.Locale.US, "%.1f Hz", it) } ?: "Unavailable"))
                Text("Maximum sample interval: " + (timing.maxIntervalMs?.takeIf { state.connected }?.let { String.format(java.util.Locale.US, "%.2f ms", it) } ?: "Unavailable") + " · " + gapRating.label(), color = gapRating.color())
                Text("Samples in window: " + timing.samples)
                Text("Sample jitter: " + (timing.jitterMs?.takeIf { state.connected }?.let { String.format(java.util.Locale.US, "%.2f ms", it) } ?: "Unavailable") + " · " + jitterRating.label(), color = jitterRating.color())
                Text("Idle gaps over 250 ms: " + timing.idleGaps)
                Text("Active-motion sample rate: " + (timing.activeRateHz?.takeIf { state.connected }?.let { String.format(java.util.Locale.US, "%.1f Hz", it) } ?: "Unavailable") +
                    " · " + rateRating.label(), color = rateRating.color())
                Text("Active-motion jitter: " + (timing.activeJitterMs?.takeIf { state.connected }?.let { String.format(java.util.Locale.US, "%.2f ms", it) } ?: "Unavailable"))
                Text("Move the sticks to measure. Window metrics include idle gaps; active-motion figures skip gaps longer than 250 ms. Neither value is a hardware HID poll rate.", fontSize = 11.sp)
                Text("Updates submitted/s: " + String.format(java.util.Locale.US, "%.1f", submissionRate))
                Text("Dispatch to JNI: " + (dispatchLatency?.takeIf { state.connected }?.let { String.format(java.util.Locale.US, "%.3f ms", it) } ?: "Unavailable") + " · " + dispatchRating.label(), color = dispatchRating.color())
                Text("Raw report to sent: Unavailable")
                val health = com.hdrdualcontroller.app.dualsense.ControllerTimingHealth.label(
                    state.connected, timing, android.os.SystemClock.uptimeMillis() * 1_000_000L, timing.lastSampleNs)
                Text("Sample timing health: " + health, color = when(health) { "Consistent" -> MetricHealth.GOOD; "Variable" -> MetricHealth.FAIR; "Irregular" -> MetricHealth.POOR; "Idle" -> MetricHealth.UNKNOWN; else -> MetricHealth.UNKNOWN }.color(),
					modifier = Modifier)
                Text("Move the sticks continuously to assess timing. Android events are not raw HID reports.", fontSize = 11.sp,
					modifier = Modifier)
                TextButton(onClick = {
                    liveControllerTiming.reset()
                    com.hdrdualcontroller.app.dualsense.liveHidResponseTiming.reset()
                    timing = liveControllerTiming.snapshot(android.os.SystemClock.uptimeMillis() * 1_000_000L)
                }, modifier = Modifier.dpadTarget()) { Text("Reset measurements") }
    }
}

@Composable
private fun HeadphoneCircle(plugged: Boolean?, enabled: Boolean, focusModifier: Modifier = Modifier)
{
	val active = plugged == true
	val description = stringResource(when(plugged) {
		true -> R.string.dualsense_card_headphones_connected
		false -> R.string.dualsense_card_jack_unplugged
		null -> R.string.first_sin_headset_unknown
	})
	Box(
		modifier = focusModifier
			.size(36.dp)
			.clip(CircleShape)
			.background(if(active) Color(0x668B5CF6) else Color(0x33FFFFFF))
			.border(1.dp, if(active) Color(0xAAA78BFA) else Color(0x33727272), CircleShape)
			.alpha(if(enabled && plugged != null) 1f else 0.35f)
			.semantics { contentDescription = description },
		contentAlignment = Alignment.Center
	) {
		Icon(
			painterResource(R.drawable.ic_headphones), contentDescription = null,
			tint = if(active) Color.White else Color(0xB0FFFFFF), modifier = Modifier.size(19.dp))
	}
}

/** Battery ring: faint full track, a white arc for the percentage (green while charging) and the number inside. */
@Composable
private fun BatteryRing(percent: Int?, charging: Boolean, enabled: Boolean)
{
	val text = percent?.coerceIn(0, 100)?.toString() ?: "--"
	val description = stringResource(R.string.dualsense_card_battery_description, text) +
		(if(charging) ", " + stringResource(R.string.dualsense_card_charging) else "")
	val arcColor = if(charging) Color(0xFF4ADE80) else Color.White
	Box(
		modifier = Modifier.size(42.dp).alpha(if(enabled) 1f else 0.35f).semantics { contentDescription = description },
		contentAlignment = Alignment.Center
	) {
		Canvas(Modifier.fillMaxSize()) {
			val stroke = 3.dp.toPx()
			val inset = stroke / 2f + 0.5f
			val topLeft = Offset(inset, inset)
			val arcSize = Size(size.width - 2 * inset, size.height - 2 * inset)
			drawCircle(Color(0xFF272727), radius = size.minDimension / 2f)
			drawArc(Color.White.copy(alpha = 0.28f), -90f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
			if(percent != null)
			{
				val p = percent.coerceIn(0, 100)
				val sweep = if(p >= 100) 360f else (p * 3.6f).coerceAtMost(356f)
				drawArc(arcColor.copy(alpha = 0.95f), -90f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
			}
			else
				drawArc(Color.White.copy(alpha = 0.6f), -90f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
		}
		Row(verticalAlignment = Alignment.CenterVertically) {
			if(charging)
				Icon(
					painterResource(R.drawable.ic_dualsense_charging), contentDescription = null,
					tint = Color(0xFF4ADE80), modifier = Modifier.size(9.dp).padding(end = 1.dp))
			Text(text, color = Color.White, fontSize = if(text.length >= 3) 11.sp else 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
		}
	}
}


