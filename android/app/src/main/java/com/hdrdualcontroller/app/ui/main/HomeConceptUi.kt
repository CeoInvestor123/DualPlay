// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collect
import com.hdrdualcontroller.app.R
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.tvActivate
import com.hdrdualcontroller.app.ui.tvConfirm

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
	val artworkPs5: Boolean = ps5,
    val hardwareModel: String = if(ps5) "PS5" else "PS4"
)

@Composable
internal fun TvNavRail(
	active: String,
	onHome: () -> Unit,
	onControllers: () -> Unit,
	onPerformance: () -> Unit,
	onSettings: () -> Unit,
	railFocus: FocusRequester? = null,
    onHomeRight: (() -> Unit)? = null
)
{
	Column(
		Modifier.width(168.dp).fillMaxHeight().padding(12.dp),
		verticalArrangement = Arrangement.spacedBy(8.dp)
	) {
		Text("FIRST SIN", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold,
			modifier = Modifier.padding(8.dp))
		RailItem("Home", active == "home", onHome, if(active == "home") railFocus else null, onHomeRight)
		RailItem("Controllers", active == "controllers", onControllers, if(active == "controllers") railFocus else null)
		RailItem("Performance", active == "performance", onPerformance, if(active == "performance") railFocus else null)
		RailItem("Settings", active == "settings", onSettings, if(active == "settings") railFocus else null)
	}
}

@Composable
private fun RailItem(label: String, selected: Boolean, onClick: () -> Unit, focus: FocusRequester? = null, onRight: (() -> Unit)? = null)
{
	val shape = RoundedCornerShape(12.dp)
	var focused by remember { mutableStateOf(false) }
	Box(
		Modifier.fillMaxWidth().heightIn(min = 56.dp)
			.then(if(focus != null) Modifier.focusRequester(focus) else Modifier)
            .onPreviewKeyEvent {
                if(onRight != null && it.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                    it.key == androidx.compose.ui.input.key.Key.DirectionRight) {
                    onRight()
                    true
                } else false
            }
			.clip(shape)
			.onFocusChanged { focused = it.hasFocus }
			.background(if(focused) Color(0x265CFFFF) else if(selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent)
			.border(if(focused) 3.dp else 0.dp, if(focused) Color(0xFF5CFFFF) else Color.Transparent, shape)
			.tvActivate(onClick = onClick)
			.dpadTarget(shape)
			.padding(horizontal = 12.dp, vertical = 12.dp),
		contentAlignment = Alignment.CenterStart
	) { Text(label, color = if(focused) Color.White else if(selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ConsoleCarousel(
	items: List<HomeCarouselItem>,
	selectedId: String?,
	onSelect: (HomeCarouselItem) -> Unit,
	onAdd: () -> Unit,
	television: Boolean,
	railFocus: FocusRequester? = null,
    selectedFocus: FocusRequester? = null,
	onOpenChoice: ((HomeCarouselItem) -> Unit)? = null
)
{
    val selectedIndex = items.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Your consoles", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            if(!television)
                OutlinedButton(onClick = onAdd, modifier = Modifier.dpadTarget()) { Text("+ Add console") }
        }
        if(items.isNotEmpty() && !television) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(items, key = { _, item -> item.id }) { _, item ->
                    FilterChip(selected = item.id == selectedId, onClick = { onSelect(item) },
                        label = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.dpadTarget())
                }
            }
            // One full card per viewport: release a drag to snap and update the Local/Away target.
            val pager = rememberPagerState(initialPage = selectedIndex, pageCount = { items.size })
            val currentItems by rememberUpdatedState(items)
            val currentSelect by rememberUpdatedState(onSelect)
            LaunchedEffect(selectedIndex, items.map { it.id }) {
                if(pager.currentPage != selectedIndex) pager.animateScrollToPage(selectedIndex)
            }
            LaunchedEffect(pager) {
                snapshotFlow { pager.settledPage }.drop(1).collect { page ->
                    currentItems.getOrNull(page)?.let(currentSelect)
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.fillMaxWidth(), pageSpacing = 12.dp,
                key = { index -> items[index].id }) { page ->
                val item = items[page]
                ConsoleArtworkCard(item, page, item.id == selectedId, Modifier.fillMaxWidth().height(190.dp)) {
                    onSelect(item)
                    onOpenChoice?.invoke(item)
                }
            }
        } else if(items.isNotEmpty()) {
            val listState = rememberLazyListState()
            val ownFocus = remember(items.map { it.id }) { List(items.size) { FocusRequester() } }
            val cardFocus = ownFocus.mapIndexed { index, requester -> if(index == selectedIndex) selectedFocus ?: requester else requester }
            val scope = rememberCoroutineScope()
            LaunchedEffect(selectedIndex, items.size) { listState.animateScrollToItem(selectedIndex) }
            LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(vertical = 4.dp)) {
                itemsIndexed(items, key = { _, item -> item.id }) { index, item ->
                    ConsoleArtworkCard(
                        item, index, item.id == selectedId,
                        Modifier.width((androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * .24f).coerceIn(150f, 260f).dp).height(230.dp)
                            .focusRequester(cardFocus[index])
                            .focusProperties {
                                if(index == 0 && railFocus != null) left = railFocus
                                else if(index > 0) left = cardFocus[index - 1]
                                if(index < items.lastIndex) right = cardFocus[index + 1]
                            }
                            .onPreviewKeyEvent { event ->
                                if(event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                if(event.key == androidx.compose.ui.input.key.Key.DirectionRight && index < items.lastIndex) {
                                    scope.launch {
                                        listState.animateScrollToItem(index + 1)
                                        runCatching { cardFocus[index + 1].requestFocus() }
                                    }
                                    true
                                } else if(event.key == androidx.compose.ui.input.key.Key.DirectionLeft && index > 0) {
                                    scope.launch {
                                        listState.animateScrollToItem(index - 1)
                                        runCatching { cardFocus[index - 1].requestFocus() }
                                    }
                                    true
                                } else false
                            }
                    ) {
                        onSelect(item)
                        onOpenChoice?.invoke(item)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsoleArtworkCard(item: HomeCarouselItem, index: Int, selected: Boolean, modifier: Modifier, onSelect: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Column(modifier.clip(shape).background(MaterialTheme.colorScheme.surface)
        .border(if(selected) 4.dp else 1.dp, if(selected) item.accent else MaterialTheme.colorScheme.outlineVariant, shape)
        .dpadTarget(shape).tvActivate(onClick = onSelect).padding(12.dp)) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Image(painterResource(if(item.artworkPs5) R.drawable.firstsin_ps5_art else if(item.hardwareModel == "PS4 Pro") R.drawable.firstsin_ps4_pro_art else R.drawable.firstsin_ps4_art),
                contentDescription = null, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit)
            Box(Modifier.align(Alignment.TopStart).size(28.dp).background(item.accent, CircleShape), contentAlignment = Alignment.Center) {
                Text("${index + 1}", color = Color.Black, fontWeight = FontWeight.Bold)
            }
        }
        Text(item.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(item.hardwareModel, color = item.accent, style = MaterialTheme.typography.labelLarge)
        Text(item.status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if(item.notRegistered) Text("Not registered", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
internal fun ConsoleActionRow(
	onUse: () -> Unit,
	onRename: () -> Unit,
	onHide: () -> Unit,
	onDelete: () -> Unit
)
{
	Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		OutlinedButton(onClick = onUse, modifier = Modifier.heightIn(min = 48.dp).dpadTarget()) { Text("Use this one", maxLines = 1) }
		OutlinedButton(onClick = onRename, modifier = Modifier.heightIn(min = 48.dp).dpadTarget()) { Text("Rename", maxLines = 1) }
		OutlinedButton(onClick = onHide, modifier = Modifier.heightIn(min = 48.dp).dpadTarget()) { Text("Hide", maxLines = 1) }
		OutlinedButton(onClick = onDelete, modifier = Modifier.heightIn(min = 48.dp).dpadTarget()) { Text("Delete", maxLines = 1) }
	}
}

@Composable
internal fun ConsoleConnectBar(
	item: HomeCarouselItem?,
	onLocal: () -> Unit,
	onAway: () -> Unit,
	onDetails: (() -> Unit)? = null,
	localFocus: FocusRequester? = null,
	awayFocus: FocusRequester? = null,
    television: Boolean = false,
    detailsFocus: FocusRequester? = null,
    upFocus: FocusRequester? = null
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
				modifier = Modifier.weight(1f).heightIn(min = 48.dp).then(if(localFocus != null) Modifier.focusRequester(localFocus) else Modifier).focusProperties { up = upFocus ?: FocusRequester.Default; if(television && item.awayAvailable && awayFocus != null) right = awayFocus else if(television && detailsFocus != null) right = detailsFocus }.tvConfirm(enabled = item.localAvailable, onClick = onLocal).dpadTarget(),
				colors = ButtonDefaults.buttonColors()
			) { Text("Local") }
			OutlinedButton(
				onClick = onAway,
				enabled = item.awayAvailable,
				modifier = Modifier.weight(1f).heightIn(min = 48.dp)
					.then(if(awayFocus != null) Modifier.focusRequester(awayFocus) else Modifier)
					.focusProperties { up = upFocus ?: FocusRequester.Default; if(television && item.localAvailable && localFocus != null) left = localFocus; if(television && detailsFocus != null) right = detailsFocus }.tvConfirm(enabled = item.awayAvailable, onClick = onAway).dpadTarget()
			) { Text("Away (PSN)") }
            if(television && onDetails != null)
                OutlinedButton(onClick = onDetails, modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    .then(if(detailsFocus != null) Modifier.focusRequester(detailsFocus) else Modifier)
                    .focusProperties { up = upFocus ?: FocusRequester.Default; if(item.awayAvailable && awayFocus != null) left = awayFocus else if(item.localAvailable && localFocus != null) left = localFocus }
                    .tvConfirm(enabled = true, onClick = onDetails).dpadTarget()) { Text("Console details") }
        }
        if(!television && onDetails != null)
			OutlinedButton(onClick = onDetails, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()) {
				Text("Console details")
			}
		if(!item.localAvailable)
			Text(item.localHint ?: "Local is unavailable until this console is registered or discovered on the current Wi-Fi.",
				style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
		if(item.awayAvailable)
			Text("Away (PSN) available", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
	}
}
