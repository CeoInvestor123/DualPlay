// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.util.Log
import android.view.InputDevice
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay
import com.hdrdualcontroller.app.dualsense.DualSenseEdge
import com.hdrdualcontroller.app.dualsense.DualSenseEdgeMonitor
import com.hdrdualcontroller.app.input.ButtonMapping
import com.hdrdualcontroller.app.input.LivePhysicalInput
import com.hdrdualcontroller.app.input.LiveSnapshot
import com.hdrdualcontroller.app.input.PhysicalInputState
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.tvActivate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.input.ControllerLayout
import com.hdrdualcontroller.app.input.ControllerProfile
import com.hdrdualcontroller.app.input.MapSource
import com.hdrdualcontroller.app.input.PsButton
import com.hdrdualcontroller.app.ui.AppScaffold

private val Accent = Color(0xFFFFC857)

private fun ControllerLayout.titleRes() = when(this)
{
	ControllerLayout.PLAYSTATION -> R.string.map_layout_playstation
	ControllerLayout.XBOX -> R.string.map_layout_xbox
	ControllerLayout.SWITCH -> R.string.map_layout_switch
	ControllerLayout.OTHER -> R.string.map_layout_other
}

private val FACE = listOf(MapSource.CROSS, MapSource.MOON, MapSource.BOX, MapSource.PYRAMID)
private val SHOULDERS = listOf(MapSource.L1, MapSource.R1, MapSource.L2, MapSource.R2)
private val STICKS = listOf(MapSource.L3, MapSource.R3, MapSource.DPAD_UP, MapSource.DPAD_DOWN, MapSource.DPAD_LEFT, MapSource.DPAD_RIGHT)
private val SYSTEM = listOf(MapSource.SHARE, MapSource.OPTIONS, MapSource.TOUCHPAD, MapSource.PS, MapSource.MUTE)
private val EDGE = listOf(MapSource.EDGE_LEFT_BACK, MapSource.EDGE_RIGHT_BACK, MapSource.EDGE_LEFT_FN, MapSource.EDGE_RIGHT_FN)

/**
 * NIXANI v28: Settings > Controller > Button mapping. The content ([ControllerMappingContent]) is shared with the in-stream sheet
 * (v29). While this screen is visible the controller's key and joystick events and, over Bluetooth or USB, its HID report (Edge back
 * and Fn buttons, Mute) are read so the row of whichever button you press lights up.
 */
@Composable
fun ControllerMappingScreen(onBack: () -> Unit, onOpenKeyLearning: () -> Unit)
{
	val context = LocalContext.current
	val prefs = remember { Preferences(context) }
	val physical = remember { PhysicalInputState(ButtonMapping.parse(prefs.buttonRemap, prefs.swapCrossMoon)) }
	val edgeMonitor = remember {
		DualSenseEdgeMonitor(context, { physical.polledBits = it }, { Log.i("DualPlay", it) }, { true })
	}
	LifecycleResumeEffect(Unit) {
		LivePhysicalInput.state = physical
		edgeMonitor.start()
		onPauseOrDispose {
			edgeMonitor.stop()
			LivePhysicalInput.state = null
			physical.clear()
		}
	}
	AppScaffold(title = stringResource(R.string.preferences_button_remap_title), onBack = onBack) { padding ->
		Column(Modifier.padding(padding).verticalScroll(rememberScrollState()))
		{
			ControllerMappingContent(prefs, live = { physical.snapshot() }, onChanged = { _, _, what -> Log.i("DualPlay", "Button mapping: " + what) },
				onOpenKeyLearning = onOpenKeyLearning)
		}
	}
}

/** Inline Home preview shares the same physical events and persisted profile as full mapping. */
@Composable
fun HomeLiveMappingPanel() {
    val context = LocalContext.current
    val prefs = remember { Preferences(context) }
    val physical = remember { PhysicalInputState(ButtonMapping.parse(prefs.buttonRemap, prefs.swapCrossMoon)) }
    val monitor = remember { DualSenseEdgeMonitor(context, { physical.polledBits = it }, { Log.i("DualPlay", it) }, { true }) }
    LifecycleResumeEffect(physical) {
        LivePhysicalInput.state = physical
        monitor.start()
        onPauseOrDispose {
            monitor.stop()
            if(LivePhysicalInput.state === physical) LivePhysicalInput.state = null
            physical.clear()
        }
    }
    ControllerMappingContent(prefs, live = { physical.snapshot() }, onChanged = { _, _, _ -> }, compact = true)
}

/**
 * The whole mapping UI without a scaffold or scrolling (the caller provides both): layout chips, grouped rows with a dropdown of the
 * PS5 target, the Edge back buttons, stick and touchpad options, reset. Every change is saved at once and reported to [onChanged]
 * (layout, new profile, a log text). [live] is polled about 20 times a second to light up the rows being pressed and to draw the
 * stick and trigger values.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ControllerMappingContent(
	prefs: Preferences,
	live: () -> LiveSnapshot,
	onChanged: (ControllerLayout, ControllerProfile, String) -> Unit,
	onOpenKeyLearning: (() -> Unit)? = null,
	compact: Boolean = false,
	streamSheet: Boolean = false,
	firstRowFocus: androidx.compose.ui.focus.FocusRequester? = null,
	doneFocus: androidx.compose.ui.focus.FocusRequester? = null)
{
	val context = LocalContext.current
	var connected by remember { mutableStateOf<InputDevice?>(null) }
    androidx.compose.runtime.DisposableEffect(context) {
        fun refreshDevice() {
            connected = runCatching {
                InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter {
                    !it.isVirtual && (it.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
                        it.sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK)
                }.let { devices ->
                    devices.firstOrNull { it.vendorId == 0x054c && (it.productId == 0x0ce6 || it.productId == 0x0df2) }
                        ?: devices.firstOrNull()
                }
            }.getOrNull()
        }
        val manager = context.getSystemService(android.hardware.input.InputManager::class.java)
        val listener = object : android.hardware.input.InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = refreshDevice()
            override fun onInputDeviceRemoved(deviceId: Int) = refreshDevice()
            override fun onInputDeviceChanged(deviceId: Int) = refreshDevice()
        }
        refreshDevice()
        manager?.registerInputDeviceListener(listener, android.os.Handler(android.os.Looper.getMainLooper()))
        onDispose { manager?.unregisterInputDeviceListener(listener) }
    }
	val detected = connected?.let { ControllerLayout.detect(it.vendorId, it.productId, it.name) }

	// The layout of the connected controller is the one being edited (and the one a stream uses); a chip lets you edit another.
	var chosen by remember { mutableStateOf<ControllerLayout?>(null) }
	val layout = chosen ?: detected ?: ControllerLayout.parse(prefs.controllerLayout) ?: ControllerLayout.PLAYSTATION
	var profile by remember(layout) { mutableStateOf(ControllerProfile.parse(prefs.controllerProfile(layout))) }

	val snapshot = remember { mutableStateOf(LiveSnapshot.EMPTY) }
	val tv = com.hdrdualcontroller.app.ui.rememberTelevision()
	LaunchedEffect(tv) {
		while(true)
		{
			val s = live()
			if(s != snapshot.value)
				snapshot.value = s
			delay(16)
		}
	}

	fun update(p: ControllerProfile, what: String)
	{
		profile = p
		prefs.setControllerProfile(layout, p.serialize())
		onChanged(layout, p, what + " (layout " + layout + ")")
	}

	Column(Modifier.padding(bottom = if(tv) 8.dp else 24.dp))
	{
		if(!tv && !compact)
			Text(stringResource(R.string.map_header), style = MaterialTheme.typography.bodyMedium,
				color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(16.dp))

		if(!compact) Card(Modifier.padding(horizontal = 16.dp, vertical = if(tv) 4.dp else 6.dp)) {
			Column(Modifier.padding(if(tv) 10.dp else 16.dp)) {
                if(!tv) {
				Text(stringResource(R.string.map_controller_label), style = MaterialTheme.typography.labelLarge, color = Accent)
				Text(
					if(connected != null && detected != null)
						stringResource(R.string.map_controller_layout, connected?.name ?: "", stringResource(detected.titleRes()))
					else stringResource(R.string.map_controller_none),
					style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
                }
				FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
					ControllerLayout.entries.forEach { option ->
						FilterChip(
							selected = option == layout,
							onClick = { chosen = option; prefs.controllerLayout = option.name },
							label = { Text(stringResource(option.titleRes()), maxLines = 1, softWrap = false) },
							modifier = Modifier.dpadTarget())
					}
				}
				if(!tv)
				{
					Text(stringResource(R.string.map_only_physical), style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
					Text(stringResource(R.string.map_live_hint), style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
				}
			}
		}

		val change = { source: MapSource, target: PsButton? ->
			update(profile.withTarget(source, target), source.name + " -> " + (target?.name ?: "Nothing"))
		}
		val changeFocus = remember { androidx.compose.ui.focus.FocusRequester() }
		DualSenseLivePad(
			layout = layout,
			profile = profile,
			live = snapshot,
			edge = connected?.let { DualSenseEdge.isEdge(it.vendorId, it.productId, it.name) } == true,
			onChange = change,
			productId = connected?.productId ?: 0,
			descriptor = connected?.descriptor,
			controllerName = connected?.name, changeFocus = changeFocus)
		if(streamSheet)
		{
			val sources = FACE + SHOULDERS + STICKS + SYSTEM +
				if(connected?.let { DualSenseEdge.isEdge(it.vendorId, it.productId, it.name) } == true || connected == null) EDGE else emptyList()
			StreamMappingColumns(sources, layout, profile, snapshot, change, firstRowFocus, if(tv) changeFocus else doneFocus)
		}
		else if(!compact)
		{
			Group(R.string.map_group_face, FACE, layout, profile, snapshot, change)
			Group(R.string.map_group_shoulders, SHOULDERS, layout, profile, snapshot, change)
			Group(R.string.map_group_sticks, STICKS, layout, profile, snapshot, change)
			Group(R.string.map_group_system, SYSTEM, layout, profile, snapshot, change)
			if(connected?.let { DualSenseEdge.isEdge(it.vendorId, it.productId, it.name) } == true || connected == null)
				Group(R.string.map_group_edge, EDGE, layout, profile, snapshot, change, accent = true, note = R.string.map_edge_note)
		}

		if(!compact) {
		GroupTitle(R.string.map_group_options)
		Card(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
			Column {
				ToggleRow(R.string.map_opt_swap_title, R.string.map_opt_swap_summary, profile.swapSticks) { update(profile.copy(swapSticks = it), "swap sticks=" + it) }
				HorizontalDivider()
				ToggleRow(R.string.map_opt_flip_left_title, R.string.map_opt_flip_summary, profile.flipLeftY) { update(profile.copy(flipLeftY = it), "flip left Y=" + it) }
				HorizontalDivider()
				ToggleRow(R.string.map_opt_flip_right_title, R.string.map_opt_flip_summary, profile.flipRightY) { update(profile.copy(flipRightY = it), "flip right Y=" + it) }
				HorizontalDivider()
				DeadZoneRow(R.string.map_opt_dz_left_title, profile.deadZoneLeft, snapshot, left = true) { update(profile.copy(deadZoneLeft = it), "dead zone left=" + it + "%") }
				HorizontalDivider()
				DeadZoneRow(R.string.map_opt_dz_right_title, profile.deadZoneRight, snapshot, left = false) { update(profile.copy(deadZoneRight = it), "dead zone right=" + it + "%") }
				HorizontalDivider()
				SensitivityRow("Left stick sensitivity", profile.sensitivityLeft) { update(profile.copy(sensitivityLeft = it), "sensitivity left=$it%") }
                HorizontalDivider()
                SensitivityRow("Right stick sensitivity", profile.sensitivityRight) { update(profile.copy(sensitivityRight = it), "sensitivity right=$it%") }
                HorizontalDivider()
				ToggleRow(R.string.map_opt_touchpad_title, R.string.map_opt_touchpad_summary, profile.touchpadPressOnly) { update(profile.copy(touchpadPressOnly = it), "touchpad press only=" + it) }
			}
		}

		OutlinedButton(
			onClick = { update(ControllerProfile(), "reset to defaults") },
			modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).dpadTarget()
		) {
			Column(horizontalAlignment = Alignment.CenterHorizontally) {
				Text(stringResource(R.string.map_reset_title))
				Text(stringResource(R.string.map_reset_summary, stringResource(layout.titleRes())), style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant)
			}
		}

		if(onOpenKeyLearning != null)
			ListItem(
				headlineContent = { Text(stringResource(R.string.map_advanced_keys_title)) },
				supportingContent = { Text(stringResource(R.string.map_advanced_keys_summary)) },
				modifier = Modifier.tvActivate(onClick = onOpenKeyLearning).dpadTarget())
		}
	}
}

@Composable
private fun StreamMappingColumns(
	sources: List<MapSource>,
	layout: ControllerLayout,
	profile: ControllerProfile,
	live: State<LiveSnapshot>,
	onChange: (MapSource, PsButton?) -> Unit,
	firstRowFocus: androidx.compose.ui.focus.FocusRequester?,
	doneFocus: androidx.compose.ui.focus.FocusRequester?
)
{
	val tv = com.hdrdualcontroller.app.ui.rememberTelevision()
    val rows = sources.chunked(2)
	val requesters = remember(sources) { sources.associateWith { androidx.compose.ui.focus.FocusRequester() } }
	var focused by remember { mutableStateOf(sources.firstOrNull()) }
	var openFor by remember { mutableStateOf<MapSource?>(null) }
    var pickerSource by remember { mutableStateOf<MapSource?>(null) }
	var previousPressed by remember { mutableStateOf(emptySet<MapSource>()) }
	LaunchedEffect(live.value.pressed) {
		val nowPressed = live.value.pressed.filter { it in sources }.toSet()
		val pressed = PadViewPolicy.directRemapPress(previousPressed, nowPressed, pickerSource != null || openFor != null)
		previousPressed = nowPressed
        // Directional input is UI navigation, not a request to jump to a D-pad
        // mapping row. Cross activates the focused row, Circle remains Back.
        if(tv || pressed == null) return@LaunchedEffect
        focused = pressed
        val index = sources.indexOf(pressed)
        if(index >= 0) {
            runCatching { rowRequester(index / 2, index % 2, pressed, rows[index / 2], firstRowFocus, requesters).requestFocus() }
            openFor = pressed
        }
	}
	LaunchedEffect(firstRowFocus) {
		kotlinx.coroutines.delay(40)
		// The side panel starts at the live artwork. Only standalone callers
		// with an explicit initial target should scroll down to the mapping list.
		if(firstRowFocus != null) runCatching { firstRowFocus.requestFocus() }
	}
	Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
		Text(if(tv) "Select a row and press OK to remap." else "Select a row and press OK to remap. Other physical buttons open their mapping directly.", style = MaterialTheme.typography.bodySmall)
		rows.forEachIndexed { rowIndex, pair ->
			Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				pair.forEachIndexed { column, source ->
					val requester = rowRequester(rowIndex, column, source, pair, firstRowFocus, requesters)
					Box(Modifier.weight(1f)) {
						MappingRow(
							label = stringResource(mappingLabel(layout, source)),
							accent = source.name.startsWith("EDGE_"),
							target = profile.target(source),
							isDefault = profile.target(source) == source.defaultTarget,
							live = live,
							source = source,
							onPick = { onChange(source, it) },
							forceOpen = openFor == source,
							onOpened = { openFor = null },
                            onMenuVisibility = { shown -> if(shown) pickerSource = source else if(pickerSource == source) pickerSource = null },
							onFocused = { focused = source },
							streamSheet = true,
							modifier = Modifier
								.focusRequester(requester)
								.focusProperties {
									if(column == 0 && pair.size > 1) right = requesters.getValue(pair[1])
									if(column == 1) left = rowRequester(rowIndex, 0, pair[0], pair, firstRowFocus, requesters)
									if(rowIndex == 0 && doneFocus != null) up = doneFocus
                                    if(rowIndex > 0) {
                                        val previous = rows[rowIndex - 1]
                                        val c = column.coerceAtMost(previous.lastIndex)
                                        up = rowRequester(rowIndex - 1, c, previous[c], previous, firstRowFocus, requesters)
                                    }
                                    if(rowIndex < rows.lastIndex) {
                                        val next = rows[rowIndex + 1]
                                        val c = column.coerceAtMost(next.lastIndex)
                                        down = rowRequester(rowIndex + 1, c, next[c], next, firstRowFocus, requesters)
                                    }
								})
					}
				}
			}
		}
	}
}

private fun rowRequester(
	rowIndex: Int,
	column: Int,
	source: MapSource,
	pair: List<MapSource>,
	firstRowFocus: androidx.compose.ui.focus.FocusRequester?,
	requesters: Map<MapSource, androidx.compose.ui.focus.FocusRequester>
) = if(rowIndex == 0 && column == 0 && firstRowFocus != null) firstRowFocus else requesters.getValue(source)

@Composable
private fun GroupTitle(title: Int, accent: Boolean = false)
{
	Text(stringResource(title), style = MaterialTheme.typography.labelLarge, color = if(accent) Accent else MaterialTheme.colorScheme.primary,
		modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 2.dp))
}

@Composable
private fun Group(title: Int, sources: List<MapSource>, layout: ControllerLayout, profile: ControllerProfile, live: State<LiveSnapshot>,
	onChange: (MapSource, PsButton?) -> Unit, accent: Boolean = false, note: Int? = null)
{
	GroupTitle(title, accent)
	Card(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
		Column {
			sources.forEachIndexed { i, source ->
				if(i > 0)
					HorizontalDivider()
				MappingRow(
					label = stringResource(mappingLabel(layout, source)),
					accent = accent,
					target = profile.target(source),
					isDefault = profile.target(source) == source.defaultTarget,
					live = live,
					source = source,
					onPick = { onChange(source, it) })
			}
			if(note != null)
				Text(stringResource(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.padding(16.dp))
		}
	}
}

/** Accent border and tint around a label or a target while its button is held. */
private fun Modifier.liveHighlight(on: Boolean): Modifier =
	if(on) this.background(Color(0x66E8C547), RoundedCornerShape(10.dp)).border(3.dp, Color(0xFFE8C547), RoundedCornerShape(10.dp)) else this

@Composable
private fun MappingRow(label: String, accent: Boolean, target: PsButton?, isDefault: Boolean, live: State<LiveSnapshot>, source: MapSource, onPick: (PsButton?) -> Unit, forceOpen: Boolean = false, onOpened: () -> Unit = {}, onFocused: () -> Unit = {}, streamSheet: Boolean = false, modifier: Modifier = Modifier, onMenuVisibility: (Boolean) -> Unit = {})
{
	var open by remember { mutableStateOf(false) }
	LaunchedEffect(forceOpen) { if(forceOpen) { open = true; onOpened() } }
    LaunchedEffect(open) { onMenuVisibility(open) }
	// Read the live state here so only the rows whose pressed state changes recompose.
	val snap = live.value
	val pressed = source in snap.pressed
	val analog = when(source) { MapSource.L2 -> snap.l2; MapSource.R2 -> snap.r2; else -> 0 }
	Row(
		modifier.fillMaxWidth().heightIn(min = if(streamSheet) 44.dp else 64.dp).onFocusChanged { if(it.isFocused) onFocused() }.dpadTarget().tvActivate { open = true }.padding(start = 10.dp, end = 10.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(
			label + (if(analog > 0) "  " + (analog * 100 / 255) + "%" else ""),
			Modifier.weight(1f).liveHighlight(pressed).padding(horizontal = 8.dp, vertical = 8.dp),
			color = if(pressed || accent) Accent else Color.Unspecified,
			fontWeight = if(pressed) FontWeight.Bold else null)
		Box(Modifier.padding(start = 8.dp)) {
			Box(Modifier.liveHighlight(pressed)) {
				TextButton(onClick = { open = true }, modifier = Modifier.then(if(streamSheet) Modifier.focusProperties { canFocus = false } else Modifier).dpadTarget()) {
					Text(
						stringResource(target?.labelRes() ?: R.string.map_nothing) + " ▾",
						color = if(pressed) Accent else if(isDefault) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
						fontWeight = if(pressed) FontWeight.Bold else null)
				}
			}
			DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
				DropdownMenuItem(text = { Text(stringResource(R.string.map_nothing)) }, onClick = { open = false; onPick(null) }, modifier = Modifier.dpadTarget())
				PsButton.entries.forEach { ps ->
					DropdownMenuItem(text = { Text(stringResource(ps.labelRes())) }, onClick = { open = false; onPick(ps) }, modifier = Modifier.dpadTarget())
				}
			}
		}
	}
}

@Composable
private fun ToggleRow(title: Int, summary: Int, checked: Boolean, onChange: (Boolean) -> Unit)
{
	ListItem(
		headlineContent = { Text(stringResource(title)) },
		supportingContent = { Text(stringResource(summary)) },
		trailingContent = { Switch(checked = checked, onCheckedChange = null) },
		modifier = Modifier.tvActivate { onChange(!checked) }.dpadTarget())
}

@Composable
private fun SensitivityRow(title: String, value: Int, onChange: (Int) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f))
            Text("$value%", color = MaterialTheme.colorScheme.primary)
        }
        Slider(value = value.toFloat(), onValueChange = { onChange(it.toInt()) },
            valueRange = 50f..150f, steps = 19, modifier = Modifier.dpadTarget())
        Text("100% is linear. Higher values increase small movements; full stick travel is unchanged.",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun DeadZoneRow(title: Int, value: Int, live: State<LiveSnapshot>, left: Boolean, onChange: (Int) -> Unit)
{
	val snap = live.value
	val raw = if(left) snap.left else snap.right
	Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically) {
			Text(stringResource(title), Modifier.weight(1f))
			Text(stringResource(R.string.map_opt_dz_value, value), color = MaterialTheme.colorScheme.primary)
		}
		Slider(value = value.toFloat(), onValueChange = { onChange(it.toInt()) }, valueRange = 0f..ControllerProfile.MAX_DEAD_ZONE.toFloat(), steps = ControllerProfile.MAX_DEAD_ZONE - 1, modifier = Modifier.dpadTarget())
		// Live stick deflection (0..50% of full travel) with the dead zone marked: a drifting stick shows up as a bar past the line.
		val shown = (raw / 0.5f).coerceIn(0f, 1f)
		val mark = (value / 100f / 0.5f).coerceIn(0f, 1f)
		Row(verticalAlignment = Alignment.CenterVertically) {
			Box(Modifier.weight(1f).height(8.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))) {
				Box(Modifier.fillMaxWidth(shown).height(8.dp).background(if(raw * 100f > value) Accent else MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)))
				Box(Modifier.fillMaxWidth(mark).height(8.dp)) {
					Box(Modifier.align(Alignment.CenterEnd).width(2.dp).height(8.dp).background(Color.White))
				}
			}
			Text(stringResource(R.string.map_live_value, (raw * 100).toInt()), style = MaterialTheme.typography.bodySmall,
				modifier = Modifier.padding(start = 8.dp).widthIn(min = 72.dp))
		}
		Text(stringResource(R.string.map_opt_dz_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.padding(top = 4.dp))
	}
}
