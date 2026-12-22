// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.common.ConsoleAppearance
import com.hdrdualcontroller.app.common.ConsoleAppearanceStore
import com.hdrdualcontroller.app.common.getDatabase
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private val ConsoleSwatches = listOf(
	0xFFE8C547.toInt(), 0xFFA78BFA.toInt(), 0xFF1D4ED8.toInt(),
	0xFFE11D2E.toInt(), 0xFF4ADE80.toInt(), 0xFF4FE3E9.toInt()
)

private data class ConsoleChoice(val key: String, val label: String)

@Composable
fun ConsoleAppearanceSettingsPane()
{
	val context = LocalContext.current
	val store = remember { ConsoleAppearanceStore(context) }
	var choices by remember { mutableStateOf(emptyList<ConsoleChoice>()) }
	var selected by remember { mutableStateOf<ConsoleChoice?>(null) }
	var name by remember { mutableStateOf("") }
	var accent by remember { mutableStateOf<Int?>(null) }
	var artwork by remember { mutableStateOf(ConsoleAppearance.ARTWORK_AUTO) }
	var saved by remember { mutableStateOf(false) }

	LaunchedEffect(Unit) {
		choices = withContext(Dispatchers.IO) {
			getDatabase(context).registeredHostDao().getAll().first().map { host ->
				ConsoleChoice("local:" + host.serverMac, host.serverNickname?.ifBlank { null } ?: ("Console " + host.serverMac))
			}
		}
		if(selected == null) selected = choices.firstOrNull()
		selected?.let { choice ->
			val look = store.get(choice.key)
			name = look.displayName ?: choice.label
			accent = look.accentArgb
			artwork = look.artwork
		}
	}

	Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
		Text("Console setup", style = MaterialTheme.typography.headlineSmall)
		Text("Rename a console on this device and pick an accent. Registration keys, PINs, and PSN credentials stay unchanged.",
			style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
		if(choices.isEmpty())
			Text("Register a console first. PSN-only names can be saved with key psn:<duid> after the console appears on Home.",
				style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
		choices.forEach { choice ->
			FilterChip(
				selected = selected?.key == choice.key,
				onClick = {
					selected = choice
					val look = store.get(choice.key)
					name = look.displayName ?: choice.label
					accent = look.accentArgb
					artwork = look.artwork
					saved = false
				},
				label = { Text(store.displayName(choice.key, choice.label)) },
				modifier = Modifier.heightIn(min = 48.dp).dpadTarget()
			)
		}
		OutlinedTextField(
			value = name,
			onValueChange = { name = it; saved = false },
			label = { Text("Display name") },
			singleLine = true,
			modifier = Modifier.fillMaxWidth().dpadTarget()
		)
		Text("Console color", style = MaterialTheme.typography.titleMedium)
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			ConsoleSwatches.forEach { swatch ->
				Box(
					Modifier.size(40.dp)
						.background(swatch.toComposeColor(), CircleShape)
						.border(3.dp, if(accent == swatch) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape)
						.dpadTarget(CircleShape)
				) {
					androidx.compose.material3.TextButton(onClick = { accent = swatch; saved = false },
						modifier = Modifier.size(40.dp).dpadTarget(CircleShape)) { Text("") }
				}
			}
		}
		Text("Hardware artwork", style = MaterialTheme.typography.titleMedium)
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			listOf(ConsoleAppearance.ARTWORK_AUTO to "Auto", ConsoleAppearance.ARTWORK_PS5 to "PS5", ConsoleAppearance.ARTWORK_PS4 to "PS4")
				.forEach { (id, label) ->
					FilterChip(selected = artwork == id, onClick = { artwork = id; saved = false },
						label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp).dpadTarget())
				}
		}
		Button(
			onClick = {
				val choice = selected ?: return@Button
				store.put(choice.key, ConsoleAppearance(ConsoleAppearanceStore.sanitizeName(name).ifBlank { null }, accent, artwork))
				saved = true
			},
			enabled = selected != null,
			modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()
		) { Text("Save changes") }
		if(saved) Text("Saved on this device.", color = MaterialTheme.colorScheme.primary)
	}
}

@Composable
fun UniversalSyncSettingsPane()
{
	Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
		Text("Universal Sync", style = MaterialTheme.typography.headlineSmall)
		Text("Roadmap only. First Sin does not pair devices or copy settings over Wi-Fi in this build.",
			style = MaterialTheme.typography.bodyMedium)
		Text("Appearance, console names, controller mapping, and streaming preferences stay on this device until a real local pairing flow ships.",
			style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
		Text("No paired device. No sync status is reported.",
			style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}
