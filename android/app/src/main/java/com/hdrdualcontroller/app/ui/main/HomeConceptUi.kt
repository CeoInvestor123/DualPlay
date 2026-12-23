// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.tvActivate

internal data class HomeCarouselItem(
	val id: String,
	val name: String,
	val ps5: Boolean,
	val localAvailable: Boolean,
	val awayAvailable: Boolean,
	val accent: Color,
	val status: String,
	val notRegistered: Boolean = false,
	val localHint: String? = null,
	val awayPrimaryPs4: Boolean = false
)

@Composable
internal fun TvNavRail(
	active: String,
	onHome: () -> Unit,
	onControllers: () -> Unit,
	onPerformance: () -> Unit,
	onSettings: () -> Unit
)
{
	Column(
		Modifier.width(168.dp).fillMaxHeight().padding(12.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp)
	) {
		Text("FIRST SIN", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
			modifier = Modifier.padding(8.dp))
		RailItem("Home", active == "home", onHome)
		RailItem("Controllers", active == "controllers", onControllers)
		RailItem("Performance", active == "performance", onPerformance)
		RailItem("Settings", active == "settings", onSettings)
	}
}

@Composable
private fun RailItem(label: String, selected: Boolean, onClick: () -> Unit)
{
	val shape = RoundedCornerShape(12.dp)
	Box(
		Modifier.fillMaxWidth().heightIn(min = 48.dp)
			.clip(shape)
			.background(if(selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent)
			.border(if(selected) 2.dp else 0.dp, if(selected) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
			.tvActivate(onClick = onClick)
			.dpadTarget(shape)
			.padding(horizontal = 12.dp, vertical = 10.dp),
		contentAlignment = Alignment.CenterStart
	) { Text(label, color = if(selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
}

@Composable
internal fun ConsoleCarousel(
	items: List<HomeCarouselItem>,
	selectedId: String?,
	onSelect: (HomeCarouselItem) -> Unit,
	onAdd: () -> Unit,
	television: Boolean
)
{
	val listState = rememberLazyListState()
	val prefs = LocalContext.current.getSharedPreferences("homeUi", 0)
	var grid by remember { mutableStateOf(prefs.getBoolean("tvConsoleGrid", false)) }
	val selectedIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
	LaunchedEffect(selectedIndex, items.size, grid, television) {
		if(items.isNotEmpty() && (!television || !grid)) listState.animateScrollToItem(selectedIndex)
	}
	Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			Text("Your consoles", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
			OutlinedButton(onClick = onAdd, modifier = Modifier.dpadTarget()) { Text("+ Add console") }
		}
		if(!television && items.isNotEmpty())
		{
			LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				itemsIndexed(items) { _, item ->
					FilterChip(
						selected = item.id == selectedId,
						onClick = { onSelect(item) },
						label = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
						modifier = Modifier.dpadTarget()
					)
				}
			}
		}
		if(television) {
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				FilterChip(selected = !grid, onClick = { grid = false; prefs.edit().putBoolean("tvConsoleGrid", false).apply() },
					label = { Text("Carousel") }, modifier = Modifier.dpadTarget())
				FilterChip(selected = grid, onClick = { grid = true; prefs.edit().putBoolean("tvConsoleGrid", true).apply() },
					label = { Text("Grid") }, modifier = Modifier.dpadTarget())
			}
		}
		if(television && grid) {
			BoxWithConstraints(Modifier.fillMaxWidth()) {
				val columns = HomeConsolePolicy.consoleColumns(maxWidth.value.toInt(), true)
				Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
					items.chunked(columns).forEachIndexed { rowIndex, row ->
						Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
							row.forEachIndexed { colIndex, item ->
								androidx.compose.runtime.key(item.id) {
									ConsoleTile(item, rowIndex * columns + colIndex, item.id == selectedId,
										Modifier.weight(1f).height(152.dp)) { onSelect(item) }
								}
							}
							repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
						}
					}
				}
			}
		} else {
			LazyRow(state = listState, contentPadding = PaddingValues(vertical = 4.dp),
				horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
					ConsoleTile(item, index, item.id == selectedId,
						Modifier.width(if(television) 220.dp else 188.dp).height(if(television) 220.dp else 204.dp)) { onSelect(item) }
				}
			}
		}
	}
}

@Composable
private fun ConsoleTile(item: HomeCarouselItem, index: Int, selected: Boolean, modifier: Modifier, onSelect: () -> Unit)
{
	val shape = RoundedCornerShape(18.dp)
	Column(modifier.clip(shape).background(MaterialTheme.colorScheme.surface)
		.border(if(selected) 3.dp else 1.dp, if(selected) item.accent else MaterialTheme.colorScheme.outlineVariant, shape)
		.tvActivate(onClick = onSelect).dpadTarget(shape).padding(12.dp),
		verticalArrangement = Arrangement.SpaceBetween) {
		Box(Modifier.size(28.dp).background(item.accent, CircleShape), contentAlignment = Alignment.Center) {
			Text("${index + 1}", color = Color.Black, fontWeight = FontWeight.Bold)
		}
		Column {
			Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
			Text(if(item.ps5) "PS5" else "PS4", color = item.accent, style = MaterialTheme.typography.labelLarge)
			Text(item.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
			if(item.notRegistered)
				Text("Not registered", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
		}
	}
}

@Composable
internal fun ConsoleConnectBar(
	item: HomeCarouselItem?,
	onLocal: () -> Unit,
	onAway: () -> Unit
)
{
	if(item == null) return
	Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
			Text(item.name, style = MaterialTheme.typography.titleLarge, color = item.accent, modifier = Modifier.weight(1f))
			Text(item.status, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
		}
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Button(
				onClick = onLocal,
				enabled = item.localAvailable,
				modifier = Modifier.weight(1f).heightIn(min = 48.dp).dpadTarget(),
				colors = ButtonDefaults.buttonColors()
			) { Text("Local") }
			OutlinedButton(
				onClick = onAway,
				enabled = item.awayAvailable,
				modifier = Modifier.weight(1f).heightIn(min = 48.dp).dpadTarget()
			) { Text(if(item.awayPrimaryPs4) "Away (Primary PS4)" else "Away (PSN)") }
		}
		if(!item.localAvailable)
			Text(item.localHint ?: "Local is unavailable until this console is registered or discovered on the current Wi-Fi.",
				style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
		if(item.awayAvailable)
			Text(if(item.awayPrimaryPs4) "Away connects to your account’s primary PS4" else "Away (PSN) available", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
	}
}
