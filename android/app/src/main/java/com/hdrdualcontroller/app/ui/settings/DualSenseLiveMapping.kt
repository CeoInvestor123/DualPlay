// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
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
	controllerName: String? = null
)
{
	val context = LocalContext.current
	val tv = rememberTelevision()
	val accent = MaterialTheme.colorScheme.primary
	var rear by remember { mutableStateOf(false) }
	var selected by remember(edge, productId) { mutableStateOf(if(edge) MapSource.EDGE_LEFT_BACK else MapSource.CROSS) }
	var pick by remember { mutableStateOf(false) }
	val snap = live.value
	val playstation = layout == ControllerLayout.PLAYSTATION
	val shellKey = ControllerShellStore.key(descriptor, controllerName, productId)
	var shell by remember(shellKey, productId, edge) {
		mutableStateOf(ControllerShellStore.get(context, shellKey, productId, edge || productId == DualSenseEdge.PRODUCT_EDGE))
	}
	LaunchedEffect(snap.pressed) {
		snap.pressed.firstOrNull { edge || !it.name.startsWith("EDGE_") }?.let { selected = it }
	}

	Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Text("DualSense Live", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
			Text(if(edge) "DualSense Edge" else if(playstation) "DualSense" else layout.name, color = accent)
		}
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
			if(!tv && edge)
			{
				FilterChip(selected = !rear, onClick = { rear = false }, label = { Text("Front") }, modifier = Modifier.dpadTarget())
				FilterChip(selected = rear, onClick = { rear = true }, label = { Text("Rear") }, modifier = Modifier.dpadTarget())
			}
			Text("Shell:", style = MaterialTheme.typography.labelLarge)
			FilterChip(selected = shell == ControllerShellStore.WHITE, onClick = {
				shell = ControllerShellStore.WHITE
				ControllerShellStore.put(context, shellKey, shell)
			}, label = { Text("White") }, modifier = Modifier.dpadTarget())
			FilterChip(selected = shell == ControllerShellStore.BLACK, onClick = {
				shell = ControllerShellStore.BLACK
				ControllerShellStore.put(context, shellKey, shell)
			}, label = { Text("Black") }, modifier = Modifier.dpadTarget())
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
                        { onChange(selected, selected.defaultTarget) }, Modifier.fillMaxWidth())
                }
            }
            if(tv) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        StandardControllerArt(shell == ControllerShellStore.BLACK, snap, selected) { selected = it }
                        LiveAnalogBars(snap, accent)
                    }
                    Column(Modifier.weight(1f)) { controls() }
                }
            } else {
                StandardControllerArt(shell == ControllerShellStore.BLACK, snap, selected) { selected = it }
                LiveAnalogBars(snap, accent)
                controls()
            }
        }
        else if(tv)
		{
			Row(
				Modifier.fillMaxWidth().heightIn(min = 280.dp),
				horizontalArrangement = Arrangement.spacedBy(12.dp),
				verticalAlignment = Alignment.CenterVertically
			) {
				ControllerArt(rear = false, black = shell == ControllerShellStore.BLACK, snap = snap, selected = selected, accent = accent,
					modifier = Modifier.weight(1.15f)) { selected = it }
				ControllerArt(rear = true, black = shell == ControllerShellStore.BLACK, snap = snap, selected = selected, accent = accent,
					modifier = Modifier.weight(0.82f)) { selected = it }
				MappingCallout(
					source = selected,
					target = profile.target(selected),
					isDefault = profile.target(selected) == selected.defaultTarget,
					pick = pick,
					onPickOpen = { pick = true },
					onPickClose = { pick = false },
					onPick = { pick = false; onChange(selected, it) },
					onReset = { onChange(selected, selected.defaultTarget) },
					modifier = Modifier.weight(1.05f).widthIn(min = 220.dp)
				)
			}
		}
		else
		{
			ControllerArt(rear = rear, black = shell == ControllerShellStore.BLACK, snap = snap, selected = selected, accent = accent,
				modifier = Modifier.fillMaxWidth()) { selected = it }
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
		if(tv && edge) LiveAnalogBars(snap, accent)
		Text(if(edge) "Highlights follow the physical controller. Press a DualSense button or tap the artwork to remap." else "Press a physical button or select a button to remap.",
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
	modifier: Modifier = Modifier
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
				modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget(),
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
			if(!rear)
			{
				val light = accent.copy(alpha = 0.85f)
				drawRoundRect(
					light,
					Offset(fitted.x + fitted.w * 0.314f, fitted.y + fitted.h * 0.145f),
					Size(fitted.w * 0.022f, fitted.h * 0.175f),
					androidx.compose.ui.geometry.CornerRadius(8f, 8f)
				)
				drawRoundRect(
					light,
					Offset(fitted.x + fitted.w * 0.670f, fitted.y + fitted.h * 0.145f),
					Size(fitted.w * 0.022f, fitted.h * 0.175f),
					androidx.compose.ui.geometry.CornerRadius(8f, 8f)
				)
			}
			hits(rear, fitted).forEach { hit ->
				val pressed = hit.source in snap.pressed
				val chosen = hit.source == selected
				val paddle = hit.source == MapSource.EDGE_LEFT_BACK || hit.source == MapSource.EDGE_RIGHT_BACK
				if(paddle)
				{
					val rw = hit.r * 1.15f
					val rh = hit.r * 2.15f
					if(pressed)
						drawRoundRect(accent.copy(alpha = 0.28f), Offset(hit.x - rw, hit.y - rh), Size(rw * 2f, rh * 2f), androidx.compose.ui.geometry.CornerRadius(18f, 18f))
					if(pressed || chosen)
						drawRoundRect(accent, Offset(hit.x - rw, hit.y - rh), Size(rw * 2f, rh * 2f), androidx.compose.ui.geometry.CornerRadius(18f, 18f), style = Stroke(width = if(chosen) 4.5f else 3f))
				}
				else
				{
					if(pressed)
						drawCircle(accent.copy(alpha = 0.40f), hit.r * 1.7f, Offset(hit.x, hit.y))
					if(pressed || chosen)
						drawCircle(accent, hit.r, Offset(hit.x, hit.y), style = Stroke(width = if(chosen) 4.5f else 3f))
				}
				if(hit.source == MapSource.L3 || hit.source == MapSource.R3)
				{
					val ax = if(hit.source == MapSource.L3) snap.leftX else snap.rightX
					val ay = if(hit.source == MapSource.L3) snap.leftY else snap.rightY
					drawCircle(accent.copy(alpha = 0.9f), hit.r * 0.28f, Offset(hit.x + ax * hit.r * 0.7f, hit.y + ay * hit.r * 0.7f))
					if(snap.left > 0.08f && hit.source == MapSource.L3 || snap.right > 0.08f && hit.source == MapSource.R3)
						drawArc(accent, -40f, 80f + (if(hit.source == MapSource.L3) snap.left else snap.right) * 200f, false,
							Offset(hit.x - hit.r, hit.y - hit.r), Size(hit.r * 2, hit.r * 2), style = Stroke(width = 4f))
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
			hit(MapSource.EDGE_RIGHT_BACK, 0.692f, 0.590f, 0.062f)
		)
	}
	return listOf(
		hit(MapSource.L2, 0.217f, 0.050f, 0.048f),
		hit(MapSource.R2, 0.807f, 0.050f, 0.048f),
		hit(MapSource.L1, 0.219f, 0.105f, 0.040f),
		hit(MapSource.R1, 0.805f, 0.105f, 0.040f),
		hit(MapSource.SHARE, 0.356f, 0.193f, 0.026f),
		hit(MapSource.OPTIONS, 0.644f, 0.193f, 0.026f),
		hit(MapSource.TOUCHPAD, 0.507f, 0.295f, 0.095f),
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


/** The standard status vector has a distinct 160x100 viewport; its own hit geometry
 * avoids drawing Edge Fn/paddle overlays on a regular DualSense. */
@Composable
private fun StandardControllerArt(black: Boolean, snap: LiveSnapshot, selected: MapSource, onSelect: (MapSource) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    val points = remember { listOf(
        Triple(MapSource.DPAD_UP, 31f, 34f), Triple(MapSource.DPAD_DOWN, 31f, 52f),
        Triple(MapSource.DPAD_LEFT, 22f, 43f), Triple(MapSource.DPAD_RIGHT, 40f, 43f),
        Triple(MapSource.PYRAMID, 129f, 34f), Triple(MapSource.CROSS, 129f, 56f),
        Triple(MapSource.BOX, 118f, 45f), Triple(MapSource.MOON, 140f, 45f),
        Triple(MapSource.L3, 61f, 58f), Triple(MapSource.R3, 99f, 58f),
        Triple(MapSource.TOUCHPAD, 80f, 29f)
    ) }
    Box(Modifier.fillMaxWidth().height(160.dp)) {
        Image(painterResource(if(black) R.drawable.controller_status_standard_black else R.drawable.controller_status_standard_white),
            contentDescription = "Standard controller front", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures { offset ->
                val scale = minOf(size.width / 160f, size.height / 100f)
                val x = (size.width - 160f * scale) / 2
                val y = (size.height - 100f * scale) / 2
                points.minByOrNull { (_, px, py) ->
                    val dx = offset.x - x - px * scale; val dy = offset.y - y - py * scale
                    dx * dx + dy * dy
                }?.let { (source, px, py) ->
                    val dx = offset.x - x - px * scale; val dy = offset.y - y - py * scale
                    if(dx * dx + dy * dy <= 100f * scale * scale) onSelect(source)
                }
            }
        }) {
            val scale = minOf(size.width / 160f, size.height / 100f)
            val origin = Offset((size.width - 160f * scale) / 2, (size.height - 100f * scale) / 2)
            points.forEach { (source, px, py) ->
                val center = origin + Offset(px * scale, py * scale)
                val radius = (if(source == MapSource.L3 || source == MapSource.R3) 10f else 5f) * scale
                if(source in snap.pressed) drawCircle(accent.copy(alpha = 0.35f), radius * 1.4f, center)
                if(source in snap.pressed || source == selected) drawCircle(accent, radius, center, style = Stroke(width = 2f * scale))
                if(source == MapSource.L3 || source == MapSource.R3) {
                    val x = if(source == MapSource.L3) snap.leftX else snap.rightX
                    val y = if(source == MapSource.L3) snap.leftY else snap.rightY
                    drawCircle(accent, radius * .22f, center + Offset(x * radius * .75f, y * radius * .75f))
                }
            }
        }
    }
}
