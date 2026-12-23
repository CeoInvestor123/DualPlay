// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.input.ControllerLayout
import com.hdrdualcontroller.app.input.ControllerProfile
import com.hdrdualcontroller.app.input.LiveSnapshot
import com.hdrdualcontroller.app.input.MapSource
import com.hdrdualcontroller.app.input.PsButton
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.tvActivate

private val Gold = Color(0xFFFFC857)
private val Body = Color(0xFFE8E6EA)
private val BodyDark = Color(0xFF2A2C33)
private val Glow = Color(0xFFFFC857)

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
	onChange: (MapSource, PsButton?) -> Unit
)
{
	var rear by remember { mutableStateOf(false) }
	var selected by remember { mutableStateOf(MapSource.EDGE_LEFT_BACK) }
	var pick by remember { mutableStateOf(false) }
	val snap = live.value
	val playstation = layout == ControllerLayout.PLAYSTATION

	Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Text("DualSense Live", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
			Text(if(edge) "DualSense Edge" else if(playstation) "DualSense" else layout.name, color = Gold)
		}
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			FilterChip(selected = !rear, onClick = { rear = false }, label = { Text("Front") }, modifier = Modifier.dpadTarget())
			FilterChip(selected = rear, onClick = { rear = true }, label = { Text("Rear") }, modifier = Modifier.dpadTarget())
		}
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Box(Modifier.weight(1.2f).height(if(rear) 220.dp else 260.dp)
				.background(Color(0xFF12141A), RoundedCornerShape(18.dp))
				.border(1.dp, Color(0xFF2E3140), RoundedCornerShape(18.dp))) {
				DualSenseCanvas(rear = rear, edge = edge || playstation, snap = snap, selected = selected) { selected = it }
			}
			MappingCallout(
				source = selected,
				target = profile.target(selected),
				isDefault = profile.target(selected) == selected.defaultTarget,
				pick = pick,
				onPickOpen = { pick = true },
				onPickClose = { pick = false },
				onPick = { pick = false; onChange(selected, it) },
				onReset = { onChange(selected, selected.defaultTarget) },
				modifier = Modifier.weight(0.8f)
			)
		}
		LiveAnalogBars(snap)
		Text("Highlights follow the physical controller. Mapping changes apply immediately, including during a stream.",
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
	Column(
		modifier
			.background(Color(0xFF1A1C24), RoundedCornerShape(16.dp))
			.border(2.dp, Gold, RoundedCornerShape(16.dp))
			.padding(14.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp)
	) {
		Text(liveSourceLabel(source), style = MaterialTheme.typography.titleMedium, color = Gold)
		Text("Maps to: ${liveTargetLabel(target)}", style = MaterialTheme.typography.bodyLarge)
		Box {
			Button(onClick = onPickOpen, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()) {
				Text("Change mapping")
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
private fun LiveAnalogBars(snap: LiveSnapshot)
{
	Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			AnalogBar("L2", snap.l2 * 100 / 255, Modifier.weight(1f))
			AnalogBar("R2", snap.r2 * 100 / 255, Modifier.weight(1f))
		}
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			AnalogBar("Left stick", (snap.left * 100).toInt(), Modifier.weight(1f))
			AnalogBar("Right stick", (snap.right * 100).toInt(), Modifier.weight(1f))
		}
	}
}

@Composable
private fun AnalogBar(label: String, percent: Int, modifier: Modifier = Modifier)
{
	Column(modifier) {
		Row {
			Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
			Text("$percent%", color = Gold, style = MaterialTheme.typography.labelLarge)
		}
		Box(Modifier.fillMaxWidth().height(8.dp).background(Color(0xFF2A2C33), RoundedCornerShape(4.dp))) {
			Box(Modifier.fillMaxWidth((percent / 100f).coerceIn(0f, 1f)).height(8.dp).background(Gold, RoundedCornerShape(4.dp)))
		}
	}
}

@Composable
private fun DualSenseCanvas(rear: Boolean, edge: Boolean, snap: LiveSnapshot, selected: MapSource, onSelect: (MapSource) -> Unit)
{
	Canvas(Modifier.fillMaxWidth().height(if(rear) 220.dp else 260.dp).pointerInput(rear, edge) {
		detectTapGestures { offset ->
			val hits = hits(rear, edge, size.width.toFloat(), size.height.toFloat())
			hits.minByOrNull { hit ->
				val dx = offset.x - hit.x
				val dy = offset.y - hit.y
				dx * dx + dy * dy
			}?.takeIf { hit ->
				val dx = offset.x - hit.x
				val dy = offset.y - hit.y
				dx * dx + dy * dy <= hit.r * hit.r * 2.2f
			}?.let { onSelect(it.source) }
		}
	}) {
		val w = size.width
		val h = size.height
		if(!rear)
		{
			drawRoundRect(Body, Offset(w * 0.08f, h * 0.18f), Size(w * 0.84f, h * 0.68f), CornerRadius(w * 0.12f, h * 0.18f))
			drawRoundRect(BodyDark, Offset(w * 0.34f, h * 0.28f), Size(w * 0.32f, h * 0.22f), CornerRadius(12f, 12f))
			drawCircle(BodyDark, w * 0.07f, Offset(w * 0.30f, h * 0.62f))
			drawCircle(BodyDark, w * 0.07f, Offset(w * 0.70f, h * 0.62f))
			drawRoundRect(Color(0xFF3A3D48), Offset(w * 0.18f, h * 0.08f), Size(w * 0.16f, h * 0.10f), CornerRadius(8f, 8f))
			drawRoundRect(Color(0xFF3A3D48), Offset(w * 0.66f, h * 0.08f), Size(w * 0.16f, h * 0.10f), CornerRadius(8f, 8f))
		}
		else
		{
			drawRoundRect(Body, Offset(w * 0.18f, h * 0.12f), Size(w * 0.64f, h * 0.76f), CornerRadius(28f, 28f))
			drawRoundRect(Color(0xFF3A3D48), Offset(w * 0.22f, h * 0.18f), Size(w * 0.18f, h * 0.10f), CornerRadius(8f, 8f))
			drawRoundRect(Color(0xFF3A3D48), Offset(w * 0.60f, h * 0.18f), Size(w * 0.18f, h * 0.10f), CornerRadius(8f, 8f))
		}
		hits(rear, edge, w, h).forEach { hit ->
			val pressed = hit.source in snap.pressed
			val chosen = hit.source == selected
			if(pressed)
				drawCircle(Glow.copy(alpha = 0.45f), hit.r * 1.55f, Offset(hit.x, hit.y))
			drawCircle(if(pressed) Glow else Color(0xFF4B4F5C), hit.r, Offset(hit.x, hit.y))
			if(chosen)
				drawCircle(Gold, hit.r + 3f, Offset(hit.x, hit.y), style = Stroke(width = 3f))
		}
	}
}

private fun hits(rear: Boolean, edge: Boolean, w: Float, h: Float): List<Hit>
{
	if(rear)
	{
		val list = mutableListOf(
			Hit(MapSource.L2, w * 0.31f, h * 0.23f, w * 0.05f),
			Hit(MapSource.R2, w * 0.69f, h * 0.23f, w * 0.05f)
		)
		if(edge)
		{
			list += Hit(MapSource.EDGE_LEFT_BACK, w * 0.38f, h * 0.52f, w * 0.045f)
			list += Hit(MapSource.EDGE_RIGHT_BACK, w * 0.62f, h * 0.52f, w * 0.045f)
			list += Hit(MapSource.EDGE_LEFT_FN, w * 0.38f, h * 0.70f, w * 0.04f)
			list += Hit(MapSource.EDGE_RIGHT_FN, w * 0.62f, h * 0.70f, w * 0.04f)
		}
		return list
	}
	return listOf(
		Hit(MapSource.L1, w * 0.22f, h * 0.16f, w * 0.045f),
		Hit(MapSource.R1, w * 0.78f, h * 0.16f, w * 0.045f),
		Hit(MapSource.L2, w * 0.22f, h * 0.08f, w * 0.04f),
		Hit(MapSource.R2, w * 0.78f, h * 0.08f, w * 0.04f),
		Hit(MapSource.SHARE, w * 0.38f, h * 0.30f, w * 0.03f),
		Hit(MapSource.OPTIONS, w * 0.62f, h * 0.30f, w * 0.03f),
		Hit(MapSource.TOUCHPAD, w * 0.50f, h * 0.36f, w * 0.08f),
		Hit(MapSource.DPAD_UP, w * 0.24f, h * 0.34f, w * 0.028f),
		Hit(MapSource.DPAD_DOWN, w * 0.24f, h * 0.46f, w * 0.028f),
		Hit(MapSource.DPAD_LEFT, w * 0.19f, h * 0.40f, w * 0.028f),
		Hit(MapSource.DPAD_RIGHT, w * 0.29f, h * 0.40f, w * 0.028f),
		Hit(MapSource.PYRAMID, w * 0.76f, h * 0.34f, w * 0.03f),
		Hit(MapSource.CROSS, w * 0.76f, h * 0.46f, w * 0.03f),
		Hit(MapSource.BOX, w * 0.71f, h * 0.40f, w * 0.03f),
		Hit(MapSource.MOON, w * 0.81f, h * 0.40f, w * 0.03f),
		Hit(MapSource.L3, w * 0.30f, h * 0.62f, w * 0.055f),
		Hit(MapSource.R3, w * 0.70f, h * 0.62f, w * 0.055f),
		Hit(MapSource.PS, w * 0.50f, h * 0.58f, w * 0.03f),
		Hit(MapSource.MUTE, w * 0.50f, h * 0.70f, w * 0.025f)
	)
}
