// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.dualsense.DualSenseEdge
import com.hdrdualcontroller.app.input.ControllerLayout
import com.hdrdualcontroller.app.input.ControllerProfile
import com.hdrdualcontroller.app.input.LiveSnapshot
import com.hdrdualcontroller.app.input.MapSource
import com.hdrdualcontroller.app.input.PsButton
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.rememberTelevision
import com.hdrdualcontroller.app.ui.tvActivate

internal fun liveSourceLabel(source: MapSource): String = when(source)
{
	MapSource.CROSS -> "Cross"
	MapSource.MOON -> "Circle"
	MapSource.BOX -> "Square"
	MapSource.PYRAMID -> "Triangle"
	MapSource.L1 -> "L1"
	MapSource.R1 -> "R1"
	MapSource.L2 -> "L2"
	MapSource.R2 -> "R2"
	MapSource.L3 -> "Left stick"
	MapSource.R3 -> "Right stick"
	MapSource.DPAD_UP -> "D-pad Up"
	MapSource.DPAD_DOWN -> "D-pad Down"
	MapSource.DPAD_LEFT -> "D-pad Left"
	MapSource.DPAD_RIGHT -> "D-pad Right"
	MapSource.SHARE -> "Create"
	MapSource.OPTIONS -> "Options"
	MapSource.TOUCHPAD -> "Touchpad"
	MapSource.PS -> "PS"
	MapSource.MUTE -> "Mute"
	MapSource.EDGE_LEFT_BACK -> "Left back button"
	MapSource.EDGE_RIGHT_BACK -> "Right back button"
	MapSource.EDGE_LEFT_FN -> "Fn Left"
	MapSource.EDGE_RIGHT_FN -> "Fn Right"
}

internal fun liveTargetLabel(target: PsButton?): String = when(target)
{
	null -> "Nothing"
	PsButton.CROSS -> "Cross"
	PsButton.MOON -> "Circle"
	PsButton.BOX -> "Square"
	PsButton.PYRAMID -> "Triangle"
	PsButton.L1 -> "L1"
	PsButton.R1 -> "R1"
	PsButton.L2 -> "L2"
	PsButton.R2 -> "R2"
	PsButton.L3 -> "L3"
	PsButton.R3 -> "R3"
	PsButton.SHARE -> "Create"
	PsButton.OPTIONS -> "Options"
	PsButton.PS -> "PS"
	PsButton.TOUCHPAD -> "Touchpad"
	PsButton.DPAD_UP -> "D-pad Up"
	PsButton.DPAD_DOWN -> "D-pad Down"
	PsButton.DPAD_LEFT -> "D-pad Left"
	PsButton.DPAD_RIGHT -> "D-pad Right"
}

private data class Hit(val source: MapSource, val x: Float, val y: Float, val r: Float)

@Composable
fun DualSenseLivePad(
	layout: ControllerLayout,
	profile: ControllerProfile,
	live: State<LiveSnapshot>,
	edge: Boolean,
	onChange: (MapSource, PsButton?) -> Unit,
	productId: Int = 0,
	descriptor: String? = null,
	controllerName: String? = null,
    changeFocus: FocusRequester = remember { FocusRequester() }
)
{
	val context = LocalContext.current
	val tv = rememberTelevision()
	val accent = Color(0xFFE8E8E8)
	var rear by remember(edge, productId) { mutableStateOf(false) }
	var selected by remember(edge, productId) { mutableStateOf(if(edge) MapSource.EDGE_LEFT_BACK else MapSource.CROSS) }
	var pick by remember { mutableStateOf(false) }
	val snap = live.value
	val playstation = layout == ControllerLayout.PLAYSTATION
	val shellKey = ControllerShellStore.key(descriptor, controllerName, productId)
	var shell by remember(shellKey, productId, edge) {
		mutableStateOf(ControllerShellStore.get(context, shellKey, productId, edge || productId == DualSenseEdge.PRODUCT_EDGE))
	}
	var padView by remember(edge, productId) { mutableStateOf(PadView.FRONT) }
	var lastTurnAt by remember { mutableStateOf(0L) }
	var pendingFocus by remember(edge, productId) { mutableStateOf<MapSource?>(null) }
    var previousPressed by remember(edge, productId) { mutableStateOf(emptySet<MapSource>()) }
	LaunchedEffect(snap.pressed, edge, productId) {
		val source = PadViewPolicy.newPress(previousPressed, snap.pressed, edge)
		previousPressed = snap.pressed
		if(source != null && !pick) {
			selected = source
            if(tv) pendingFocus = source
			val next = PadViewPolicy.viewFor(source)
			padView = next
			rear = next == PadView.REAR
			lastTurnAt = android.os.SystemClock.uptimeMillis()
		}
        val pending = pendingFocus
        if(tv && !pick && pending != null && snap.pressed.isEmpty()) {
            pendingFocus = null
            runCatching { changeFocus.requestFocus() }
        }
    }
    LaunchedEffect(lastTurnAt, padView) {
		if(padView == PadView.FRONT) return@LaunchedEffect
		kotlinx.coroutines.delay(PadViewPolicy.IDLE_RETURN_MS)
		if(android.os.SystemClock.uptimeMillis() - lastTurnAt >= PadViewPolicy.IDLE_RETURN_MS && live.value.pressed.isEmpty()) {
			padView = PadView.FRONT
			rear = false
		}
	}

	Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if(tv) 2.dp else 8.dp), verticalArrangement = Arrangement.spacedBy(if(tv) 4.dp else 10.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Text(controllerName ?: if(edge) "DualSense Edge" else if(playstation) "DualSense" else layout.name,
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
		}
		val pressedNow = snap.pressed.firstOrNull { edge || !it.name.startsWith("EDGE_") }
		if(pressedNow != null || tv)
			Text(pressedNow?.let { liveSourceLabel(it) + " → " + liveTargetLabel(profile.target(it)) } ?: "Press a button",
				style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = padView == PadView.FRONT, onClick = { padView = PadView.FRONT; rear = false; lastTurnAt = android.os.SystemClock.uptimeMillis() }, label = { Text("Front", maxLines = 1, softWrap = false) }, modifier = Modifier.dpadTarget())
            FilterChip(selected = padView == PadView.SHOULDERS, onClick = { padView = PadView.SHOULDERS; rear = false; lastTurnAt = android.os.SystemClock.uptimeMillis() }, label = { Text("Shoulders", maxLines = 1, softWrap = false) }, modifier = Modifier.dpadTarget())
            FilterChip(selected = padView == PadView.REAR, onClick = { padView = PadView.REAR; rear = true; lastTurnAt = android.os.SystemClock.uptimeMillis() }, label = { Text("Rear", maxLines = 1, softWrap = false) }, modifier = Modifier.dpadTarget())
        }
        if(!tv) Text(
            when(padView) {
                PadView.FRONT -> "View: front"
                PadView.SHOULDERS -> "View: shoulders / triggers"
                PadView.REAR -> "View: rear paddles and Fn"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Shell:", style = MaterialTheme.typography.labelLarge)
            FilterChip(selected = shell == ControllerShellStore.WHITE, onClick = {
                shell = ControllerShellStore.WHITE
                ControllerShellStore.put(context, shellKey, shell)
            }, label = { Text("White", maxLines = 1, softWrap = false) }, modifier = Modifier.dpadTarget())
            FilterChip(selected = shell == ControllerShellStore.BLACK, onClick = {
                shell = ControllerShellStore.BLACK
                ControllerShellStore.put(context, shellKey, shell)
            }, label = { Text("Black", maxLines = 1, softWrap = false) }, modifier = Modifier.dpadTarget())
        }
		if(!edge) {
            // The Edge artwork has physical paddles and Fn keys; do not show it for a standard pad.
            var sourcePicker by remember { mutableStateOf(false) }
            val controls: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Pressed: " + snap.pressed.filterNot { it.name.startsWith("EDGE_") }.joinToString(", ") { liveSourceLabel(it) }.ifEmpty { "None" })
                    Box {
                        TextButton(onClick = { sourcePicker = true }, modifier = Modifier.dpadTarget()) { Text("Select button: " + liveSourceLabel(selected)) }
                        DropdownMenu(expanded = sourcePicker, onDismissRequest = { sourcePicker = false }) {
                            MapSource.entries.filterNot { it.name.startsWith("EDGE_") }.forEach { source ->
                                DropdownMenuItem(text = { Text(liveSourceLabel(source)) }, onClick = { selected = source; sourcePicker = false }, modifier = Modifier.dpadTarget())
                            }
                        }
                    }
                    MappingCallout(selected, profile.target(selected), profile.target(selected) == selected.defaultTarget, pick,
                        { pick = true }, { pick = false }, { pick = false; onChange(selected, it) },
                        { onChange(selected, selected.defaultTarget) }, Modifier.fillMaxWidth(), changeFocus)
                }
            }
            if(tv) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TurningPadArt(edge = false, padView = padView, black = shell == ControllerShellStore.BLACK, snap = snap, selected = selected, tv = tv,
                        modifier = Modifier.weight(1f),
                        onSelect = { selected = it }, onSwipe = { padView = it; rear = it == PadView.REAR; lastTurnAt = android.os.SystemClock.uptimeMillis() })
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LiveAnalogBars(snap, accent)
                        controls()
                    }
                }
            } else {
                TurningPadArt(edge = false, padView = padView, black = shell == ControllerShellStore.BLACK, snap = snap, selected = selected, tv = tv,
                    onSelect = { selected = it }, onSwipe = { padView = it; rear = it == PadView.REAR; lastTurnAt = android.os.SystemClock.uptimeMillis() })
                LiveAnalogBars(snap, accent)
                controls()
            }
        }
        else if(tv)
		{
			Row(
				Modifier.fillMaxWidth().heightIn(min = 180.dp),
				horizontalArrangement = Arrangement.spacedBy(12.dp),
				verticalAlignment = Alignment.CenterVertically
			) {
				TurningPadArt(edge = true, padView = padView, black = shell == ControllerShellStore.BLACK, snap = snap, selected = selected, tv = tv,
					modifier = Modifier.weight(1f),
					onSelect = { selected = it }, onSwipe = { padView = it; rear = it == PadView.REAR; lastTurnAt = android.os.SystemClock.uptimeMillis() })
				Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
					LiveAnalogBars(snap, accent)
					MappingCallout(
						source = selected,
						target = profile.target(selected),
						isDefault = profile.target(selected) == selected.defaultTarget,
						pick = pick,
						onPickOpen = { pick = true },
						onPickClose = { pick = false },
						onPick = { pick = false; onChange(selected, it) },
						onReset = { onChange(selected, selected.defaultTarget) },
						modifier = Modifier.fillMaxWidth(), changeFocus = changeFocus
					)
				}
			}
		}
		else
		{
			TurningPadArt(edge = true, padView = padView, black = shell == ControllerShellStore.BLACK, snap = snap, selected = selected, tv = tv,
				modifier = Modifier.fillMaxWidth(),
				onSelect = { selected = it }, onSwipe = { padView = it; rear = it == PadView.REAR; lastTurnAt = android.os.SystemClock.uptimeMillis() })
			LiveAnalogBars(snap, accent)
			MappingCallout(
				source = selected,
				target = profile.target(selected),
				isDefault = profile.target(selected) == selected.defaultTarget,
				pick = pick,
				onPickOpen = { pick = true },
				onPickClose = { pick = false },
				onPick = { pick = false; onChange(selected, it) },
				onReset = { onChange(selected, selected.defaultTarget) },
				modifier = Modifier.fillMaxWidth()
			)
		}
		if(snap.touchPoints.isNotEmpty() || tv)
            Text("Touchpad: " + snap.touchPoints.joinToString(" · ") { (x, y) -> "$x, $y" }.ifEmpty { "—" }, style = MaterialTheme.typography.bodySmall)
        Text("Press a physical button or tap the artwork to remap.",
			style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}

@Composable
private fun MappingCallout(
	source: MapSource,
	target: PsButton?,
	isDefault: Boolean,
	pick: Boolean,
	onPickOpen: () -> Unit,
	onPickClose: () -> Unit,
	onPick: (PsButton?) -> Unit,
	onReset: () -> Unit,
	modifier: Modifier = Modifier,
    changeFocus: FocusRequester? = null
)
{
	val accent = MaterialTheme.colorScheme.primary
	Column(
		modifier
			.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
			.border(2.dp, accent, RoundedCornerShape(16.dp))
			.padding(14.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp)
	) {
		Text(liveSourceLabel(source), style = MaterialTheme.typography.titleMedium, color = accent)
		Text("Maps to: ${liveTargetLabel(target)}", style = MaterialTheme.typography.bodyLarge)
		Box {
			Button(
				onClick = onPickOpen,
				modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).then(if(changeFocus != null) Modifier.focusRequester(changeFocus) else Modifier).dpadTarget(),
				contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
			) {
				Text("Change mapping", maxLines = 1, softWrap = false)
			}
			DropdownMenu(expanded = pick, onDismissRequest = onPickClose) {
				DropdownMenuItem(text = { Text("Nothing") }, onClick = { onPick(null) }, modifier = Modifier.dpadTarget())
				PsButton.entries.forEach { ps ->
					DropdownMenuItem(text = { Text(liveTargetLabel(ps)) }, onClick = { onPick(ps) }, modifier = Modifier.dpadTarget())
				}
			}
		}
		TextButton(onClick = onReset, enabled = !isDefault, modifier = Modifier.dpadTarget()) { Text("Reset to default") }
	}
}

@Composable
private fun LiveAnalogBars(snap: LiveSnapshot, accent: Color)
{
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			AnalogBar("L2", snap.l2 * 100 / 255, accent, Modifier.weight(1f))
			AnalogBar("R2", snap.r2 * 100 / 255, accent, Modifier.weight(1f))
		}
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			AnalogBar("Left stick", (snap.left * 100).toInt(), accent, Modifier.weight(1f))
			AnalogBar("Right stick", (snap.right * 100).toInt(), accent, Modifier.weight(1f))
		}
	}
}

@Composable
private fun AnalogBar(label: String, percent: Int, accent: Color, modifier: Modifier = Modifier)
{
	Column(modifier) {
		Row {
			Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
			Text("$percent%", color = accent, style = MaterialTheme.typography.labelLarge)
		}
		Box(Modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))) {
			Box(Modifier.fillMaxWidth((percent / 100f).coerceIn(0f, 1f)).height(8.dp).background(accent, RoundedCornerShape(4.dp)))
		}
	}
}

@Composable
private fun TurningPadArt(
	edge: Boolean,
	padView: PadView,
	black: Boolean,
	snap: LiveSnapshot,
	selected: MapSource,
	tv: Boolean,
	modifier: Modifier = Modifier,
	onSelect: (MapSource) -> Unit,
	onSwipe: (PadView) -> Unit
)
{
	val accent = Color(0xFFE8E8E8)
	Crossfade(targetState = padView, animationSpec = tween(280), modifier = modifier.pointerInput(tv) {
		if(tv) return@pointerInput
		var total = 0f
		detectHorizontalDragGestures(
			onDragEnd = {
				val order = listOf(PadView.FRONT, PadView.SHOULDERS, PadView.REAR)
				val index = order.indexOf(padView)
				when {
					total < -48f -> onSwipe(order[(index + 1).coerceAtMost(order.lastIndex)])
					total > 48f -> onSwipe(order[(index - 1).coerceAtLeast(0)])
				}
				total = 0f
			},
			onHorizontalDrag = { _, drag -> total += drag }
		)
	}, label = "pad-view") { view ->
		val rear = view == PadView.REAR
		val artMod = Modifier
			.fillMaxWidth()
			.graphicsLayer {
				if(view == PadView.SHOULDERS) {
					scaleX = 1.16f
					scaleY = 1.16f
					translationY = size.height * 0.10f
				}
			}
		if(edge)
			ControllerArt(rear = rear, black = black, snap = snap, selected = selected, accent = accent, modifier = artMod, onSelect = onSelect)
		else
			StandardControllerArt(rear = rear, black = black, snap = snap, selected = selected, onSelect = onSelect)
	}
}

@Composable
private fun ControllerArt(
	rear: Boolean,
	black: Boolean,
	snap: LiveSnapshot,
	selected: MapSource,
	accent: Color,
	modifier: Modifier = Modifier,
	onSelect: (MapSource) -> Unit
)
{
	val art = when
	{
		rear && black -> R.drawable.dualsense_edge_rear_black
		rear -> R.drawable.dualsense_edge_rear_white
		black -> R.drawable.dualsense_edge_front_black
		else -> R.drawable.dualsense_edge_front_white
	}
	val aspect = if(rear) 279f / 216f else 539f / 363f
	BoxWithConstraints(
		modifier
			.aspectRatio(aspect)
			.background(Color(0xFF12141A), RoundedCornerShape(18.dp))
			.border(1.dp, Color(0xFF2E3140), RoundedCornerShape(18.dp))
	) {
		Image(
			painter = painterResource(art),
			contentDescription = if(rear) "DualSense rear" else "DualSense front",
            colorFilter = if(black) androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToScale(0.67f, 0.67f, 0.67f, 1f) }) else null,
			modifier = Modifier.fillMaxSize(),
			contentScale = ContentScale.Fit
		)
		Canvas(Modifier.fillMaxSize().pointerInput(rear) {
			detectTapGestures { offset ->
				val fitted = fittedArt(rear, size.width.toFloat(), size.height.toFloat())
				val hits = hits(rear, fitted)
				hits.minByOrNull { hit ->
					val dx = offset.x - hit.x
					val dy = offset.y - hit.y
					dx * dx + dy * dy
				}?.takeIf { hit ->
					val dx = offset.x - hit.x
					val dy = offset.y - hit.y
					dx * dx + dy * dy <= hit.r * hit.r * 2.4f
				}?.let { onSelect(it.source) }
			}
		}) {
			val fitted = fittedArt(rear, size.width, size.height)
			hits(rear, fitted).forEach { hit ->
				val pressed = hit.source in snap.pressed
				val chosen = hit.source == selected
                if(hit.source == MapSource.TOUCHPAD) {
                    snap.touchPoints.forEach { (x, y) ->
                        val px = (x / 1920f).coerceIn(0f, 1f)
                        val py = (y / 942f).coerceIn(0f, 1f)
                        drawCircle(accent, hit.r * 0.14f, Offset(hit.x + (px - .5f) * hit.r * 1.8f, hit.y + (py - .5f) * hit.r * .9f))
                    }
                }
				val paddle = hit.source == MapSource.EDGE_LEFT_BACK || hit.source == MapSource.EDGE_RIGHT_BACK
				val fn = hit.source == MapSource.EDGE_LEFT_FN || hit.source == MapSource.EDGE_RIGHT_FN
				if(paddle)
				{
					val rw = hit.r * 0.85f
					val rh = hit.r * 1.7f
					if(pressed || chosen)
						drawRoundRect(accent.copy(alpha = if(pressed) 0.42f else 0.18f), Offset(hit.x - rw, hit.y - rh), Size(rw * 2f, rh * 2f), androidx.compose.ui.geometry.CornerRadius(14f, 14f))
				}
				else
				{
					if(pressed)
						drawCircle(accent.copy(alpha = if(fn) 0.62f else 0.40f), hit.r * (if(fn) 2.1f else 1.7f), Offset(hit.x, hit.y))
					if(pressed || chosen)
						drawCircle(accent, hit.r, Offset(hit.x, hit.y), style = Stroke(width = if(chosen || fn && pressed) 4.5f else 3f))
				}
				if(hit.source == MapSource.L3 || hit.source == MapSource.R3)
				{
					val ax = if(hit.source == MapSource.L3) snap.leftX else snap.rightX
					val ay = if(hit.source == MapSource.L3) snap.leftY else snap.rightY
					if(kotlin.math.abs(ax) > 0.08f || kotlin.math.abs(ay) > 0.08f) drawCircle(accent.copy(alpha = 0.9f), hit.r * 0.28f, Offset(hit.x + ax * hit.r * 0.7f, hit.y + ay * hit.r * 0.7f))
					if(snap.left > 0.08f && hit.source == MapSource.L3 || snap.right > 0.08f && hit.source == MapSource.R3)
						drawArc(accent, -40f, 80f + (if(hit.source == MapSource.L3) snap.left else snap.right) * 200f, false,
							Offset(hit.x - hit.r, hit.y - hit.r), Size(hit.r * 2, hit.r * 2), style = Stroke(width = 4f))
				}
			}
			if(rear)
			{
				val pressedFn = snap.pressed.filter { it == MapSource.EDGE_LEFT_FN || it == MapSource.EDGE_RIGHT_FN }
				val pressedPad = snap.pressed.filter { it == MapSource.EDGE_LEFT_BACK || it == MapSource.EDGE_RIGHT_BACK }
				(pressedFn + pressedPad).forEach { source ->
					val hit = hits(true, fitted).firstOrNull { it.source == source } ?: return@forEach
					drawContext.canvas.nativeCanvas.drawText(
						liveSourceLabel(source),
						hit.x,
						hit.y + hit.r * 2.4f,
						android.graphics.Paint().apply {
							color = android.graphics.Color.WHITE
							textSize = 28f
							textAlign = android.graphics.Paint.Align.CENTER
							isAntiAlias = true
						})
				}
			}
		}
	}
}

private data class FittedArt(val x: Float, val y: Float, val w: Float, val h: Float)

private fun fittedArt(rear: Boolean, boxW: Float, boxH: Float): FittedArt
{
	val aspect = if(rear) 279f / 216f else 539f / 363f
	val boxAspect = if(boxH <= 0f) aspect else boxW / boxH
	return if(boxAspect > aspect)
	{
		val h = boxH
		val w = h * aspect
		FittedArt((boxW - w) / 2f, 0f, w, h)
	}
	else
	{
		val w = boxW
		val h = w / aspect
		FittedArt(0f, (boxH - h) / 2f, w, h)
	}
}

private fun hits(rear: Boolean, art: FittedArt): List<Hit>
{
	fun hit(source: MapSource, x: Float, y: Float, r: Float) =
		Hit(source, art.x + art.w * x, art.y + art.h * y, art.w * r)
	if(rear)
	{
		return listOf(
			hit(MapSource.L2, 0.258f, 0.139f, 0.075f),
			hit(MapSource.R2, 0.749f, 0.139f, 0.075f),
			hit(MapSource.EDGE_LEFT_BACK, 0.308f, 0.590f, 0.062f),
			hit(MapSource.EDGE_RIGHT_BACK, 0.692f, 0.590f, 0.062f),
			hit(MapSource.EDGE_LEFT_FN, 0.360f, 0.860f, 0.040f),
			hit(MapSource.EDGE_RIGHT_FN, 0.640f, 0.860f, 0.040f)
		)
	}
	return listOf(
		hit(MapSource.L2, 0.217f, 0.050f, 0.048f),
		hit(MapSource.R2, 0.807f, 0.050f, 0.048f),
		hit(MapSource.L1, 0.219f, 0.105f, 0.040f),
		hit(MapSource.R1, 0.805f, 0.105f, 0.040f),
		hit(MapSource.SHARE, 0.356f, 0.193f, 0.026f),
		hit(MapSource.OPTIONS, 0.644f, 0.193f, 0.026f),
		hit(MapSource.TOUCHPAD, 0.507f, 0.320f, 0.070f),
		hit(MapSource.DPAD_UP, 0.209f, 0.232f, 0.032f),
		hit(MapSource.DPAD_DOWN, 0.207f, 0.390f, 0.032f),
		hit(MapSource.DPAD_LEFT, 0.155f, 0.312f, 0.032f),
		hit(MapSource.DPAD_RIGHT, 0.260f, 0.308f, 0.032f),
		hit(MapSource.PYRAMID, 0.812f, 0.206f, 0.034f),
		hit(MapSource.CROSS, 0.811f, 0.422f, 0.034f),
		hit(MapSource.BOX, 0.743f, 0.313f, 0.034f),
		hit(MapSource.MOON, 0.880f, 0.312f, 0.034f),
		hit(MapSource.L3, 0.371f, 0.545f, 0.055f),
		hit(MapSource.R3, 0.629f, 0.545f, 0.055f),
		hit(MapSource.PS, 0.501f, 0.501f, 0.032f),
		hit(MapSource.MUTE, 0.497f, 0.603f, 0.028f),
		hit(MapSource.EDGE_LEFT_FN, 0.368f, 0.708f, 0.026f),
		hit(MapSource.EDGE_RIGHT_FN, 0.628f, 0.708f, 0.026f)
	)
}


/** Coordinates are measured in the 768x512 source cell used by both shell variants.
 * No Edge paddles or function buttons are present on the standard controller. */
private data class StandardHit(val source: MapSource, val x: Float, val y: Float, val radius: Float)

private fun standardHits(rear: Boolean): List<StandardHit> {
    fun p(s: MapSource, x: Int, y: Int, radius: Int) = StandardHit(s, x.toFloat(), y.toFloat(), radius.toFloat())
    return if(rear) listOf(
        p(MapSource.L1, 170, 36, 40), p(MapSource.R1, 599, 36, 40),
        p(MapSource.L2, 169, 82, 42), p(MapSource.R2, 598, 82, 42)
    ) else listOf(
        p(MapSource.L1, 173, 34, 36), p(MapSource.R1, 598, 34, 36),
        p(MapSource.SHARE, 226, 77, 16), p(MapSource.OPTIONS, 545, 77, 16),
        p(MapSource.TOUCHPAD, 384, 112, 34),
        p(MapSource.DPAD_UP, 171, 117, 23), p(MapSource.DPAD_DOWN, 171, 190, 23),
        p(MapSource.DPAD_LEFT, 136, 153, 23), p(MapSource.DPAD_RIGHT, 208, 153, 23),
        p(MapSource.PYRAMID, 600, 104, 23), p(MapSource.CROSS, 600, 203, 23),
        p(MapSource.BOX, 549, 154, 23), p(MapSource.MOON, 650, 154, 23),
        p(MapSource.L3, 274, 249, 45), p(MapSource.R3, 498, 249, 45),
        p(MapSource.PS, 385, 246, 19), p(MapSource.MUTE, 385, 291, 14)
    )
}

@Composable
private fun StandardControllerArt(rear: Boolean, black: Boolean, snap: LiveSnapshot, selected: MapSource, onSelect: (MapSource) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val points = remember(rear) { standardHits(rear) }
    val action by rememberUpdatedState(onSelect)
    val tv = rememberTelevision()
    val art = when {
        rear && black -> R.drawable.dualsense_standard_rear_black
        rear -> R.drawable.dualsense_standard_rear_white
        black -> R.drawable.dualsense_standard_front_black
        else -> R.drawable.dualsense_standard_front_white
    }
    // Keep the image and overlay fitted to the identical 3:2 source canvas.
    Box(Modifier.fillMaxWidth().height(if(tv) 210.dp else 180.dp)) {
        Image(painterResource(art), contentDescription = if(rear) "DualSense rear" else "DualSense front",
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        Canvas(Modifier.fillMaxSize().pointerInput(rear) {
            detectTapGestures { offset ->
                val scale = minOf(size.width / 768f, size.height / 512f)
                val x = (size.width - 768f * scale) / 2
                val y = (size.height - 512f * scale) / 2
                points.filter { hit ->
                    val dx = offset.x - x - hit.x * scale; val dy = offset.y - y - hit.y * scale
                    dx * dx + dy * dy <= (hit.radius * scale * 1.45f) * (hit.radius * scale * 1.45f)
                }.minByOrNull { hit ->
                    val dx = offset.x - x - hit.x * scale; val dy = offset.y - y - hit.y * scale
                    dx * dx + dy * dy
                }?.let { action(it.source) }
            }
        }) {
            val scale = minOf(size.width / 768f, size.height / 512f)
            val origin = Offset((size.width - 768f * scale) / 2, (size.height - 512f * scale) / 2)
            points.forEach { hit ->
                val center = origin + Offset(hit.x * scale, hit.y * scale)
                val radius = hit.radius * scale
                val down = hit.source in snap.pressed
                if(hit.source == MapSource.TOUCHPAD) {
                    snap.touchPoints.forEach { (x, y) ->
                        val px = (x / 1920f).coerceIn(0f, 1f)
                        val py = (y / 942f).coerceIn(0f, 1f)
                        drawCircle(accent, radius * .14f, center + Offset((px - .5f) * radius * 1.8f, (py - .5f) * radius * .9f))
                    }
                }
                if(down) drawCircle(accent.copy(alpha = 0.32f), radius * 1.35f, center)
                if(down || hit.source == selected) drawCircle(accent.copy(alpha = if(down) 1f else .55f), radius, center,
                    style = Stroke(width = (if(down) 7f else 4f) * scale))
                if(hit.source == MapSource.L3 || hit.source == MapSource.R3) {
                    val x = if(hit.source == MapSource.L3) snap.leftX else snap.rightX
                    val y = if(hit.source == MapSource.L3) snap.leftY else snap.rightY
                    drawCircle(accent, radius * .16f, center + Offset(x * radius * .75f, y * radius * .75f))
                }
                if(hit.source == MapSource.L1 || hit.source == MapSource.R1 || hit.source == MapSource.L2 || hit.source == MapSource.R2) {
                    drawContext.canvas.nativeCanvas.drawText(
                        liveSourceLabel(hit.source),
                        center.x,
                        center.y - radius - 4f,
                        android.graphics.Paint().apply {
                            color = android.graphics.Color.WHITE
                            textSize = 22f * scale
                            textAlign = android.graphics.Paint.Align.CENTER
                            isAntiAlias = true
                        })
                }
            }
        }
    }
}
