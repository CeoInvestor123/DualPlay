// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.common.ConsoleAppearance
import com.hdrdualcontroller.app.common.ConsoleAppearanceStore
import com.hdrdualcontroller.app.common.Ps4HardwareModel
import com.hdrdualcontroller.app.common.getDatabase
import com.hdrdualcontroller.app.psn.PsnRemote
import com.hdrdualcontroller.app.sync.UniversalSyncEngine
import com.hdrdualcontroller.app.sync.UniversalSyncProtocol
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.tvConfirm
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.ui.rememberTelevision
import com.hdrdualcontroller.app.ui.theme.toComposeColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val ConsoleSwatches = listOf(
	0xFFFFC857.toInt(), 0xFFA78BFA.toInt(), 0xFF60A5FA.toInt(),
	0xFFFB7185.toInt(), 0xFF4ADE80.toInt(), 0xFF4FE3E9.toInt()
)

private data class ConsoleChoice(val key: String, val label: String, val ps5: Boolean, val modelEditable: Boolean)

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun ConsoleAppearanceSettingsPane()
{
	val context = LocalContext.current
	val store = remember { ConsoleAppearanceStore(context) }
	val tv = rememberTelevision()
	var choices by remember { mutableStateOf(emptyList<ConsoleChoice>()) }
	var selected by remember { mutableStateOf<ConsoleChoice?>(null) }
	var name by remember { mutableStateOf("") }
	var accent by remember { mutableStateOf<Int?>(null) }
	var artwork by remember { mutableStateOf(ConsoleAppearance.ARTWORK_AUTO) }
	var saved by remember { mutableStateOf(false) }
    var ps4Model by remember { mutableStateOf(Ps4HardwareModel.UNKNOWN) }

	fun loadChoice(choice: ConsoleChoice)
	{
		selected = choice
		val look = store.get(choice.key)
		name = look.displayName ?: choice.label
		accent = look.accentArgb
		artwork = look.artwork
        ps4Model = store.ps4ModelOverride(choice.key)
		saved = false
	}

	LaunchedEffect(Unit) {
		choices = withContext(Dispatchers.IO) {
            // Use the same console identity policy as Home; keep registrations intact.
            val local = getDatabase(context).registeredHostDao().getAll().first().map { host ->
                com.hdrdualcontroller.app.ui.main.HomeConsoleMerge.Local(
                    "lan:" + host.serverMac, host.serverMac.toString(),
                    host.serverNickname.orEmpty(), host.target.isPS5,
                    true, false, null, false, false)
            }
            val remote = runCatching { PsnRemote.listConsoles(context) }.getOrDefault(emptyList()).map { console ->
                com.hdrdualcontroller.app.ui.main.HomeConsoleMerge.Remote(
                    console.duid, console.name, console.isPS5, true, console.synthetic) // appearance remains editable even if remote play is disabled
            }
            val account = com.hdrdualcontroller.app.psn.PsnAccountStore(context).accountId
            val linked = account?.let { context.getSharedPreferences("firstSinPrimaryPs4Links", 0).getString(it, null) }
            com.hdrdualcontroller.app.ui.main.HomeConsoleMerge.merge(local, remote, linked).map { card ->
                ConsoleChoice(card.id.replaceFirst("lan:", "local:"), card.name, card.ps5,
                    !card.ps5 && (card.id.startsWith("lan:") || remote.any { !it.synthetic && card.id == "psn:" + it.duid }))
            }
		}
		if(selected == null) choices.firstOrNull()?.let { loadChoice(it) }
	}

	var editName by remember(selected?.key) { mutableStateOf(!tv) }
    val editor: @Composable () -> Unit = {
		Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
			Text("Edit console", style = MaterialTheme.typography.headlineSmall)
			Text("Rename a console on this device and pick an accent. Registration keys, PINs, and PSN credentials stay unchanged.",
				style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if(tv && !editName) TextButton(onClick = { editName = true }, modifier = Modifier.fillMaxWidth().dpadTarget()) { Text("Rename · " + name.ifBlank { "Console" }) }
            if(editName) OutlinedTextField(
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
			androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				listOf(ConsoleAppearance.ARTWORK_AUTO to "Auto", ConsoleAppearance.ARTWORK_PS5 to "PS5", ConsoleAppearance.ARTWORK_PS4 to "PS4")
					.forEach { (id, label) ->
						FilterChip(selected = artwork == id,
							onClick = { artwork = id; saved = false },
							label = { Text(label) }, modifier = Modifier.heightIn(min = 48.dp).dpadTarget())
					}
			}
            val modelChoice = selected
            if(modelChoice?.modelEditable == true) {
                Text("PS4 hardware model / artwork", style = MaterialTheme.typography.titleMedium)
                Text("Auto uses explicit hardware model information only. If your console reports just PS4, confirm its physical model here. The confirmed model selects the matching PS4 or PS4 Pro artwork. This does not change registration or streaming limits.",
                    style = MaterialTheme.typography.bodySmall)
                Ps4HardwareModel.entries.forEach { model ->
                    FilterChip(selected = ps4Model == model, onClick = { ps4Model = model; saved = false },
                        label = { Text(if(model == Ps4HardwareModel.UNKNOWN) "Auto · " + store.detectedPs4Model(modelChoice.key).label else model.label + " (confirmed by you)") },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget())
                }
            }
			Button(
				onClick = {
					val choice = selected ?: return@Button
					store.put(choice.key, ConsoleAppearance(ConsoleAppearanceStore.sanitizeName(name).ifBlank { null }, accent, artwork))
                    if(choice.modelEditable) store.putPs4ModelOverride(choice.key, ps4Model)
					saved = true
				},
				enabled = selected != null,
				modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()
			) { Text("Save changes") }
			if(saved) Text("Saved on this device.", color = MaterialTheme.colorScheme.primary)
			val choice = selected
			if(choice != null) {
				fun hideIds(): Set<String>
				{
					val ids = mutableSetOf(choice.key)
					if(choice.key.startsWith("local:")) ids += "lan:" + choice.key.removePrefix("local:")
					return ids
				}
				OutlinedButton(onClick = {
					val prefs = context.getSharedPreferences("homeUi", 0)
					val hidden = prefs.getStringSet("hiddenConsoles", emptySet())?.toMutableSet() ?: mutableSetOf()
					hidden += hideIds()
					prefs.edit().putStringSet("hiddenConsoles", hidden).apply()
				}, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()) { Text("Hide console") }
				OutlinedButton(onClick = {
					val prefs = context.getSharedPreferences("homeUi", 0)
					val hidden = prefs.getStringSet("hiddenConsoles", emptySet())?.toMutableSet() ?: mutableSetOf()
					hidden += hideIds()
					prefs.edit().putStringSet("hiddenConsoles", hidden).apply()
					if(choice.key.startsWith("local:")) {
						val mac = runCatching { com.hdrdualcontroller.app.common.MacAddress(choice.key.removePrefix("local:")) }.getOrNull()
						if(mac != null) kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
							runCatching { getDatabase(context).registeredHostDao().deleteByMac(mac) }
						}
					}
					choices = choices.filterNot { it.key == choice.key }
					selected = null
				}, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()) { Text("Delete console") }
			}
		}
	}

		if(tv)
	{
		Row(Modifier.fillMaxWidth()) {
			Column(Modifier.weight(0.42f).padding(16.dp).focusProperties { exit = { direction ->
                if(direction == FocusDirection.Left) FocusRequester.Cancel else FocusRequester.Default
            } }.focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
				Text("Console appearance", style = MaterialTheme.typography.headlineSmall)
				if(choices.isEmpty())
					Text("Register a console or sign in to PSN to rename it here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
				choices.forEach { choice ->
					FilterChip(
						selected = selected?.key == choice.key,
						onClick = { loadChoice(choice) },
						label = { Text(store.displayName(choice.key, choice.label)) },
						modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()
					)
				}
			}
			Column(Modifier.weight(0.58f)) { editor() }
		}
	}
	else
	{
		Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
			Text("Console setup", style = MaterialTheme.typography.headlineSmall)
			choices.forEach { choice ->
				FilterChip(
					selected = selected?.key == choice.key,
					onClick = { loadChoice(choice) },
					label = { Text(store.displayName(choice.key, choice.label)) },
					modifier = Modifier.heightIn(min = 48.dp).dpadTarget()
				)
			}
			editor()
		}
	}
}

@Composable
fun UniversalSyncSettingsPane()
{
	val context = LocalContext.current
	val engine = remember { UniversalSyncEngine.get(context) }
	val state by engine.state.collectAsState()
	val scope = rememberCoroutineScope()
	var appearance by remember { mutableStateOf(true) }
	var consoles by remember { mutableStateOf(true) }
	var controller by remember { mutableStateOf(true) }
	var streaming by remember { mutableStateOf(true) }
    var receiveLogs by remember { mutableStateOf(com.hdrdualcontroller.app.sync.SyncReceiveService.enabled(context)) }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    DisposableEffect(context) {
        val prefs = context.getSharedPreferences(UniversalSyncEngine.PREFS, 0)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if(key == com.hdrdualcontroller.app.sync.SyncReceiveService.ENABLED)
                receiveLogs = com.hdrdualcontroller.app.sync.SyncReceiveService.enabled(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var sendingLog by remember { mutableStateOf(false) }
    var syncingSettings by remember { mutableStateOf(false) }
    var showPairQr by remember { mutableStateOf(false) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var pairing by remember { mutableStateOf(false) }
	var manualHost by remember { mutableStateOf("") }
	var pairCode by remember { mutableStateOf("") }
    fun acceptPairImage(bitmap: android.graphics.Bitmap?) {
        if(bitmap == null || pairing) return
        pairing = true
        scope.launch {
            try {
            val decoded = withContext(Dispatchers.Default) {
                runCatching {
                    val pixels = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    val source = com.google.zxing.RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
                    val binary = com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source))
                    com.hdrdualcontroller.app.sync.SyncPairQr.decode(com.google.zxing.qrcode.QRCodeReader().decode(binary,
                        mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)).text)
                }.getOrNull()
            }
            if(decoded == null) scanError = "Not a First Sin local pairing QR code"
            else {
                manualHost = decoded.first
                pairCode = decoded.second
                scanError = null
                // Scanning a valid First Sin local-only QR is an explicit pairing action.
                val ok = withContext(Dispatchers.IO) { engine.pairManual(decoded.first, decoded.second) }
                if(!ok) scanError = "Could not pair. Keep Universal Sync open on the other device, or retry manually."
            }
            } finally { pairing = false }
        }
    }
    val cameraScan = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap -> acceptPairImage(bitmap) }
    val imageScan = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if(uri != null) scope.launch {
            val bitmap = withContext(Dispatchers.IO) { runCatching {
                android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                    val scale = maxOf(1, (maxOf(info.size.width, info.size.height) + 1199) / 1200)
                    decoder.setTargetSampleSize(scale)
                    decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
                }
            }.getOrNull() }
            if(bitmap == null) scanError = "Could not open QR image" else acceptPairImage(bitmap)
        }
    }
	val firstFocus = remember { FocusRequester() }
	var editCode by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) {
		kotlinx.coroutines.delay(60)
		runCatching { firstFocus.requestFocus() }
	}
    LaunchedEffect(engine) {
        try {
            withContext(Dispatchers.IO) { engine.openUi() }
            awaitCancellation()
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { engine.closeUi() }
        }
    }
	// Parent Settings already scrolls. A nested verticalScroll here crashed on open
	// with "Vertically scrollable component was measured with an infinity maximum height".
	Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
		Text("Universal Sync", style = MaterialTheme.typography.headlineSmall)
		Text("Optional local Wi-Fi sync. Devices pair with a 6-digit code. PSN tokens, registration keys, and account credentials never leave this device.",
			style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
		Column(
			Modifier.fillMaxWidth()
				.border(2.dp, if(state.pairedName != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
				.padding(14.dp)
		) {
			Text(state.pairedName ?: "No paired device", style = MaterialTheme.typography.titleMedium)
			Text(state.status, color = if(state.pairedName != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
			if(state.pairingCode.isNotBlank())
				Text("This device pairing code: ${state.pairingCode}", style = MaterialTheme.typography.bodyLarge)
			state.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.logTransferStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
		}
        val toggleQr: () -> Unit = { showPairQr = !showPairQr }
        val scanQr: () -> Unit = { runCatching { cameraScan.launch(null) }.onFailure { scanError = "No camera app. Use a QR image or enter the code manually." }; Unit }
        val loadQr: () -> Unit = { runCatching { imageScan.launch("image/*") }.onFailure { scanError = "No image picker. Enter the code manually." }; Unit }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = toggleQr, modifier = Modifier.tvConfirm(onClick = toggleQr).dpadTarget()) { Text(if(showPairQr) "Hide pairing QR" else "Show pairing QR") }
            TextButton(onClick = scanQr, modifier = Modifier.tvConfirm(onClick = scanQr).dpadTarget()) { Text("Scan QR") }
            TextButton(onClick = loadQr, modifier = Modifier.tvConfirm(onClick = loadQr).dpadTarget()) { Text("QR image") }
        }
        if(showPairQr) {
            val qrBitmap by produceState<android.graphics.Bitmap?>(null, state.pairingCode) {
                value = withContext(Dispatchers.IO) {
                    engine.pairingQrText()?.let { com.hdrdualcontroller.app.psn.QrCodeBitmap.encode(it, 512) }
                }
            }
            val bitmap = qrBitmap
            if(bitmap != null) Image(bitmap.asImageBitmap(), "First Sin pairing QR", Modifier.size(180.dp))
            else Text("Pairing QR requires a local Wi-Fi address.")
        }
        if(pairing) Text("Pairing…", style = MaterialTheme.typography.bodySmall)
        scanError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if(state.peers.isEmpty())
			Text("No peers discovered yet. Stay on the same Wi-Fi, or enter the other device IP.",
				style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        fun pairDevice(peer: UniversalSyncEngine.Peer? = null) {
            if(pairing || pairCode.length != 6) return
            val code = pairCode
            val host = manualHost.trim()
            pairing = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        if(peer != null) engine.pair(peer, code) else engine.pairManual(host, code)
                    }
                } finally { pairing = false }
            }
        }
        state.peers.forEach { peer ->
            androidx.compose.runtime.key(peer.host, peer.port) {
                val pairAction: () -> Unit = { pairDevice(peer) }
                val canPair = !pairing && pairCode.length == 6
                TextButton(onClick = pairAction, enabled = canPair,
                    modifier = Modifier.tvConfirm(enabled = canPair, onClick = pairAction).dpadTarget()) { Text("Pair ${peer.name} (${peer.host})") }
            }
        }
        if(!editCode) {
            val enterCode: () -> Unit = { editCode = true }
            Button(onClick = enterCode, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .focusRequester(firstFocus).tvConfirm(onClick = enterCode).dpadTarget()) {
                Text(if(pairCode.isBlank()) "Enter pairing code" else "Pairing code $pairCode")
            }
        } else
            OutlinedTextField(value = pairCode, onValueChange = { pairCode = it.filter(Char::isDigit).take(6) },
                label = { Text("Peer pairing code") }, singleLine = true, modifier = Modifier.fillMaxWidth().dpadTarget())
        OutlinedTextField(value = manualHost, onValueChange = { manualHost = it },
            label = { Text("Manual host IP") }, singleLine = true, modifier = Modifier.fillMaxWidth().dpadTarget())
        val pairManual: () -> Unit = { pairDevice() }
        val canPairManually = !pairing && manualHost.isNotBlank() && pairCode.length == 6
        Button(onClick = pairManual, enabled = canPairManually,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).tvConfirm(enabled = canPairManually, onClick = pairManual).dpadTarget()) { Text("Pair manually") }
        SyncToggle("Appearance & themes", appearance) { appearance = it }
        SyncToggle("Console names & colors", consoles) { consoles = it }
        SyncToggle("Controller mapping & sensitivity", controller) { controller = it }
        SyncToggle("Shared streaming preferences", streaming) { streaming = it }
        val syncSettings: () -> Unit = {
            if(!syncingSettings) {
                syncingSettings = true
                val toggles = UniversalSyncProtocol.Toggles(appearance, consoles, controller, streaming)
                scope.launch {
                    try { withContext(Dispatchers.IO) { engine.syncNow(toggles) } }
                    finally { syncingSettings = false }
                }
            }
        }
        val canSyncSettings = state.pairedName != null && !syncingSettings && !sendingLog
        Button(onClick = syncSettings, enabled = canSyncSettings,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).tvConfirm(enabled = canSyncSettings, onClick = syncSettings).dpadTarget()) {
            Text(if(syncingSettings) "Syncing settings…" else "Sync now")
        }
        Text("Session logs", style = MaterialTheme.typography.titleMedium)
        Text("Both devices need Rev 10 or newer, paired on trusted local Wi-Fi. Enable Receive session logs on the receiving device to keep its paired listener running in the background. All retained local sessions, performance CSVs, PSN and crash logs, and controller diagnostics are sent together as one redacted report (up to 32 MB). Received bundles appear in Session Logs. Receive is off by default.", style = MaterialTheme.typography.bodySmall)
        SyncToggle(stringResource(R.string.first_sin_sync_receive_logs), receiveLogs) { receiveLogs = it
            if(it && android.os.Build.VERSION.SDK_INT >= 33 &&
                context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            com.hdrdualcontroller.app.sync.SyncReceiveService.setEnabled(context, it) }
        val sendDiagnostics: () -> Unit = {
            if(!sendingLog) {
                sendingLog = true
                scope.launch {
                    try { withContext(Dispatchers.IO) { engine.sendLatestSessionLog() } }
                    finally { sendingLog = false }
                }
            }
        }
        val canSend = state.pairedName != null && !sendingLog && !syncingSettings
        Button(onClick = sendDiagnostics, enabled = canSend,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).tvConfirm(enabled = canSend, onClick = sendDiagnostics).dpadTarget()) {
            Text(stringResource(if(sendingLog) R.string.first_sin_sync_sending else R.string.first_sin_sync_send_diagnostics))
        }
        if(state.pairedName != null) {
            val unpair: () -> Unit = {
                receiveLogs = false
                com.hdrdualcontroller.app.sync.SyncReceiveService.setEnabled(context, false)
                scope.launch { withContext(Dispatchers.IO) { engine.unpair() } }
            }
            TextButton(onClick = unpair, enabled = !sendingLog && !syncingSettings,
                modifier = Modifier.tvConfirm(enabled = !sendingLog && !syncingSettings, onClick = unpair).dpadTarget()) { Text("Unpair") }
        }
		Text("Authentication stays local; hardware-specific overrides are preserved.",
			style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
	}
}

@Composable
private fun SyncToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit)
{
	Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
		Text(label, Modifier.weight(1f))
		Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.tvConfirm { onChange(!checked) }.dpadTarget(CircleShape))
	}
}

