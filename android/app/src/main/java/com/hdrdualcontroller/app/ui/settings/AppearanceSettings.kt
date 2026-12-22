// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.theme.AppearanceContrast
import com.hdrdualcontroller.app.ui.theme.AppearanceResolver
import com.hdrdualcontroller.app.ui.theme.AppearanceSettings
import com.hdrdualcontroller.app.ui.theme.AppearanceStore
import com.hdrdualcontroller.app.ui.theme.ColorRole
import com.hdrdualcontroller.app.ui.theme.DisplayMode
import com.hdrdualcontroller.app.ui.theme.ThemePreset
import com.hdrdualcontroller.app.ui.theme.toComposeColor
import androidx.compose.foundation.isSystemInDarkTheme

private val Swatches = listOf(
	0xFFA78BFA.toInt(), 0xFFE8C547.toInt(), 0xFFFFD60A.toInt(), 0xFFE11D2E.toInt(),
	0xFF4FE3E9.toInt(), 0xFF4ADE80.toInt(), 0xFFF4F4F5.toInt(), 0xFF090A14.toInt(),
	0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF1D4ED8.toInt(), 0xFF7C3AED.toInt()
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceSettingsPane()
{
	val context = LocalContext.current
	val store = remember { AppearanceStore.get(context) }
	val systemDark = isSystemInDarkTheme()
	var draft by remember { mutableStateOf(store.current()) }
	var editing by remember { mutableStateOf<ColorRole?>(null) }
	val preview = AppearanceResolver.resolve(draft, systemDark)

	Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
		Text("Appearance", style = MaterialTheme.typography.headlineSmall)
		Text("Preview a palette, then apply it. The rest of First Sin updates immediately and keeps the choice after restart.",
			style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

		Text("Color theme", style = MaterialTheme.typography.titleMedium)
		FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			ThemePreset.values().forEach { preset ->
				FilterChip(
					selected = draft.preset == preset,
					onClick = {
						draft = if(preset == ThemePreset.CUSTOM)
							draft.copy(preset = ThemePreset.CUSTOM, custom = draft.custom.ifEmpty {
								AppearanceResolver.defaultCustomFrom(draft, systemDark)
							})
						else draft.copy(preset = preset)
					},
					label = { Text(preset.label) },
					modifier = Modifier.heightIn(min = 48.dp).dpadTarget()
				)
			}
		}

		Text("Display mode", style = MaterialTheme.typography.titleMedium)
		FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			DisplayMode.values().forEach { mode ->
				FilterChip(
					selected = draft.mode == mode,
					onClick = { draft = draft.copy(mode = mode) },
					label = { Text(mode.label) },
					modifier = Modifier.heightIn(min = 48.dp).dpadTarget()
				)
			}
		}

		if(draft.preset == ThemePreset.CUSTOM) {
			Text("Custom colors", style = MaterialTheme.typography.titleMedium)
			Text("Each color is independent. Unreadable text is repaired automatically.",
				style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
			ColorRole.values().forEach { role ->
				val color = draft.custom[role] ?: AppearanceResolver.defaultCustomFrom(draft, systemDark)[role] ?: 0xFF000000.toInt()
				Row(
					Modifier.fillMaxWidth().heightIn(min = 52.dp).dpadTarget().padding(vertical = 4.dp),
					verticalAlignment = Alignment.CenterVertically
				) {
					Box(Modifier.size(28.dp).background(color.toComposeColor(), CircleShape)
						.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
					Text(role.label, Modifier.weight(1f).padding(start = 12.dp))
					TextButton(onClick = { editing = role }, modifier = Modifier.dpadTarget()) { Text("Edit") }
				}
			}
		}

		ThemePreviewCard(preview.background, preview.card, preview.button, preview.onButton,
			preview.selected, preview.onSelected, preview.navigation, preview.onNavigation,
			preview.text, preview.primaryAccent, preview.overlay, preview.onOverlay)

		if(preview.contrastAdjusted)
			Text("Contrast was repaired so text stays readable on the chosen surfaces.",
				style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)

		Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
			Button(onClick = { store.apply(draft) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).dpadTarget()) {
				Text("Apply theme")
			}
			OutlinedButton(onClick = {
				store.reset()
				draft = AppearanceSettings.DEFAULT
			}, modifier = Modifier.weight(1f).heightIn(min = 48.dp).dpadTarget()) {
				Text("Reset to Default")
			}
		}
	}

	editing?.let { role ->
		val start = draft.custom[role] ?: AppearanceResolver.defaultCustomFrom(draft, systemDark)[role] ?: 0xFFA78BFA.toInt()
		ColorPickerDialog(
			title = role.label,
			initial = start,
			onDismiss = { editing = null },
			onPick = { picked ->
				draft = draft.withCustom(role, picked)
				editing = null
			}
		)
	}
}

@Composable
private fun ThemePreviewCard(
	background: Int, card: Int, button: Int, onButton: Int, selected: Int, onSelected: Int,
	navigation: Int, onNavigation: Int, text: Int, accent: Int, overlay: Int, onOverlay: Int
)
{
	Card(colors = CardDefaults.cardColors(containerColor = background.toComposeColor()),
		modifier = Modifier.fillMaxWidth().border(1.dp, accent.toComposeColor(), RoundedCornerShape(16.dp))) {
		Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
			Text("Live preview", color = text.toComposeColor(), style = MaterialTheme.typography.titleMedium)
			Box(Modifier.fillMaxWidth().background(card.toComposeColor(), RoundedCornerShape(12.dp)).padding(12.dp)) {
				Text("Console card", color = text.toComposeColor())
			}
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Box(Modifier.background(button.toComposeColor(), RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
					Text("Local", color = onButton.toComposeColor())
				}
				Box(Modifier.background(selected.toComposeColor(), RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 8.dp)) {
					Text("Selected", color = onSelected.toComposeColor())
				}
			}
			Box(Modifier.fillMaxWidth().height(36.dp).background(navigation.toComposeColor(), RoundedCornerShape(10.dp)),
				contentAlignment = Alignment.Center) {
				Text("Home   Pad   Stats   Settings", color = onNavigation.toComposeColor())
			}
			Box(Modifier.fillMaxWidth().background(overlay.toComposeColor(), RoundedCornerShape(10.dp)).padding(10.dp)) {
				Text("Controller overlay", color = onOverlay.toComposeColor())
			}
		}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColorPickerDialog(title: String, initial: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit)
{
	var hsv by remember {
		val arr = FloatArray(3)
		android.graphics.Color.colorToHSV(initial, arr)
		mutableStateOf(arr)
	}
	var hex by remember { mutableStateOf(AppearanceContrast.toHex(initial)) }
	val current = android.graphics.Color.HSVToColor(hsv)
	androidx.compose.material3.AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(title) },
		text = {
			Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
				Box(Modifier.fillMaxWidth().height(42.dp).background(Color(current), RoundedCornerShape(10.dp))
					.border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp)))
				Text("Hue")
				Slider(value = hsv[0], onValueChange = { hsv = floatArrayOf(it, hsv[1], hsv[2]); hex = AppearanceContrast.toHex(android.graphics.Color.HSVToColor(hsv)) },
					valueRange = 0f..360f, modifier = Modifier.dpadTarget())
				Text("Saturation")
				Slider(value = hsv[1], onValueChange = { hsv = floatArrayOf(hsv[0], it, hsv[2]); hex = AppearanceContrast.toHex(android.graphics.Color.HSVToColor(hsv)) },
					valueRange = 0f..1f, modifier = Modifier.dpadTarget())
				Text("Brightness")
				Slider(value = hsv[2], onValueChange = { hsv = floatArrayOf(hsv[0], hsv[1], it); hex = AppearanceContrast.toHex(android.graphics.Color.HSVToColor(hsv)) },
					valueRange = 0f..1f, modifier = Modifier.dpadTarget())
				FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
					Swatches.forEach { swatch ->
						Box(Modifier.size(36.dp).background(swatch.toComposeColor(), CircleShape)
							.border(2.dp, if(swatch == current) MaterialTheme.colorScheme.primary else Color.Transparent, CircleShape)
							.dpadTarget(CircleShape)
							.then(Modifier.padding(0.dp))
						) {
							TextButton(onClick = {
								android.graphics.Color.colorToHSV(swatch, hsv)
								hsv = hsv.copyOf()
								hex = AppearanceContrast.toHex(swatch)
							}, modifier = Modifier.size(36.dp).dpadTarget(CircleShape)) { Text("") }
						}
					}
				}
				OutlinedTextField(value = hex, onValueChange = {
					hex = it
					AppearanceContrast.parseHex(it)?.let { parsed ->
						android.graphics.Color.colorToHSV(parsed, hsv)
						hsv = hsv.copyOf()
					}
				}, label = { Text("Hex") }, singleLine = true, modifier = Modifier.fillMaxWidth().dpadTarget())
			}
		},
		confirmButton = { TextButton(onClick = { onPick(current) }, modifier = Modifier.dpadTarget()) { Text("Use color") } },
		dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.dpadTarget()) { Text("Cancel") } }
	)
}
