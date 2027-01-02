// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.common.DiscoveredDisplayHost
import com.hdrdualcontroller.app.common.DisplayHost
import com.hdrdualcontroller.app.common.ConsoleRouteMatcher
import com.hdrdualcontroller.app.common.ManualDisplayHost
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.common.Ps4HardwareModel
import com.hdrdualcontroller.app.common.ConsoleAppearanceStore
import com.hdrdualcontroller.app.common.ext.viewModelFactory
import com.hdrdualcontroller.app.common.getDatabase
import com.hdrdualcontroller.app.lib.ConnectInfo
import com.hdrdualcontroller.app.lib.DiscoveryHost
import com.hdrdualcontroller.app.main.MainViewModel
import com.hdrdualcontroller.app.psn.PsnDiag
import com.hdrdualcontroller.app.psn.PsnRemote
import com.hdrdualcontroller.app.psn.PsnRemoteConsole
import com.hdrdualcontroller.app.psn.PinlessRegistration
import com.hdrdualcontroller.app.psn.PsnAutoRegister
import com.hdrdualcontroller.app.stream.LiveStream
import com.hdrdualcontroller.app.stream.Ps4Caps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hdrdualcontroller.app.stream.HdrSupport
import com.hdrdualcontroller.app.stream.StreamActivity
import com.hdrdualcontroller.app.ui.AppScaffold
import com.hdrdualcontroller.app.ui.DrawableIcon
import com.hdrdualcontroller.app.ui.TvFocusRestore
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.rememberTelevision
import com.hdrdualcontroller.app.ui.tvActivate
import com.hdrdualcontroller.app.ui.tvConfirm
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import com.hdrdualcontroller.app.ui.settings.SettingsShortcutTile
import com.hdrdualcontroller.app.ui.theme.DualPlayColors
import com.hdrdualcontroller.app.ui.theme.toComposeColor

/** Estado visible de una consola en la tarjeta. */
private enum class ConsoleStatus(val label: Int, val color: Color)
{
	READY(R.string.status_ready, DualPlayColors.Ready),
	STANDBY(R.string.status_standby, DualPlayColors.Standby),
	UNKNOWN(R.string.status_unreachable, DualPlayColors.Off),
	MANUAL(R.string.status_manual, DualPlayColors.Off)
}

private fun DisplayHost.status() = when
{
	this is DiscoveredDisplayHost -> when(discoveredHost.state)
	{
		DiscoveryHost.State.READY -> ConsoleStatus.READY
		DiscoveryHost.State.STANDBY -> ConsoleStatus.STANDBY
		else -> ConsoleStatus.UNKNOWN
	}
	else -> ConsoleStatus.MANUAL
}


@Composable
fun MainScreen(
	onOpenSettings: () -> Unit,
	onAddManual: () -> Unit,
	onRegister: () -> Unit,
	onRegisterHost: (host: String, assignManualHostId: Long?) -> Unit,
	onEditManual: (manualHostId: Long) -> Unit,
	onPsnLogin: () -> Unit = {},
	onSyncPsnHistory: () -> Unit = {},
	onOpenVideoSettings: () -> Unit = onOpenSettings,
	onOpenControllerSettings: () -> Unit = onOpenSettings,
    onOpenLogs: () -> Unit = onOpenSettings,
	onOpenMapping: () -> Unit = onOpenControllerSettings
)
{
	val context = LocalContext.current
	val tv = rememberTelevision()
	val homeFocus = remember { FocusRequester() }
	var homeTabLaidOut by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	val viewModel: MainViewModel = viewModel(factory = viewModelFactory { MainViewModel(getDatabase(context), Preferences(context)) })
	// NIXANI: Fast connect: get PSN ready (CA file, token, STUN lists) while the console list is on screen.
	LaunchedEffect(Unit) { withContext(Dispatchers.IO) { runCatching { PsnRemote.prewarm(context) } } }

	// El descubrimiento solo corre mientras la pantalla está visible.
	LifecycleStartEffect(viewModel) {
		viewModel.discoveryManager.resume()
		onStopOrDispose { viewModel.discoveryManager.pause() }
	}

	val hosts by viewModel.displayHosts.observeAsState(emptyList())
	val registeredHosts by viewModel.registeredHosts.observeAsState(emptyList())
	LaunchedEffect(hosts) {
		val store = com.hdrdualcontroller.app.stream.HomeAddressStore(context)
		hosts.forEach { host ->
			val mac = host.registeredHost?.serverMac?.toString()
			if(mac != null && host.host.isNotBlank()) store.remember(mac, host.host)
		}
	}
	val discoveryActive by viewModel.discoveryActive.observeAsState(false)
	// NIXANI: DualSense card (battery, charging, headphone jack) at the bottom of the console list.
	val dualSenseCard = rememberDualSenseCardState()

	var activeTab by rememberSaveable { mutableStateOf(0) }
    val homeMusic = remember(context) { HomeMusicPlayer(context) }
    var homeMusicEnabled by remember(context) { mutableStateOf(HomeMusicSettings.enabled(context)) }
    val homeMusicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri != null) {
            if(HomeMusicSettings.select(context, uri)) {
                HomeMusicSettings.setEnabled(context, true)
                homeMusicEnabled = HomeMusicSettings.enabled(context)
            } else {
                Toast.makeText(context, R.string.first_sin_music_select_failed, Toast.LENGTH_LONG).show()
            }
        }
    }
    LifecycleResumeEffect(activeTab, homeMusicEnabled) {
        // Refresh after returning from Settings or the picker. If the setting changed,
        // the effect will restart with the new key before starting playback.
        val savedEnabled = HomeMusicSettings.enabled(context)
        if(savedEnabled != homeMusicEnabled) {
            homeMusicEnabled = savedEnabled
            homeMusic.stop()
        } else if(activeTab == 0 && savedEnabled) {
            homeMusic.start()
        } else {
            homeMusic.stop()
        }
        onPauseOrDispose { homeMusic.stop() }
    }
    BackHandler(enabled = activeTab != 0) { activeTab = 0 }
    var fabExpanded by rememberSaveable { mutableStateOf(false) }
	var hostToDelete by remember { mutableStateOf<ManualDisplayHost?>(null) }

	BackHandler(enabled = fabExpanded) { fabExpanded = false }

	// NIXANI: away-from-home consoles from the PSN account.
	var psnSignedIn by remember { mutableStateOf(false) }
    var psnHistoryAccount by remember { mutableStateOf<String?>(null) }
	var psnLoading by remember { mutableStateOf(false) }
	var psnError by remember { mutableStateOf<String?>(null) }
	var psnConsoles by remember { mutableStateOf<List<PsnRemoteConsole>>(emptyList()) }

	var hasRefreshToken by remember { mutableStateOf(false) }
	var historySynced by remember { mutableStateOf(false) }

	fun refreshPsn()
	{
		if(HomeLaunchPolicy.shouldSkipDuplicateRefresh(psnLoading))
			return
		psnLoading = true
		psnError = null
		scope.launch {
			try {
				// Crash-log publish, token reload and PSN I/O stay off the main thread.
				withContext(Dispatchers.IO) {
					runCatching { PsnDiag.init(context); PsnDiag.publish(context) }
				}
				scope.launch(Dispatchers.IO) { runCatching { PsnDiag.selfTest(context) }.onFailure { com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(context, "PSN self test", it) } }
				val snapshot = withContext(Dispatchers.IO) {
					runCatching {
						val store = com.hdrdualcontroller.app.psn.PsnAccountStore(context)
						val tokens = store.tokens
						Triple(tokens != null, store.accountId, tokens?.refreshToken?.isNotBlank() == true)
					}.getOrElse { Triple(false, null, false) }
				}
				historySynced = withContext(Dispatchers.IO) {
					runCatching { com.hdrdualcontroller.app.psn.PsnHistoryStore(context).tokens != null }.getOrDefault(false)
				}
				psnHistoryAccount = snapshot.second.takeIf { snapshot.first }
				psnSignedIn = snapshot.first
				hasRefreshToken = snapshot.third
				if(snapshot.first)
				{
					val result = withContext(Dispatchers.IO) { runCatching { PsnRemote.listConsoles(context) } }
					result.onSuccess { psnConsoles = it }
						.onFailure {
							if(it is PsnRemote.NotSignedInException) { psnSignedIn = false; psnHistoryAccount = null; hasRefreshToken = false }
							psnError = HomeLaunchPolicy.refreshFailureMessage(it)
						}
				}
			} catch(cancel: kotlinx.coroutines.CancellationException) {
				throw cancel
			} catch(error: Throwable) {
                com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(context, "PSN console refresh", error)
				psnError = HomeLaunchPolicy.refreshFailureMessage(error)
			} finally {
				psnLoading = false
			}
		}
	}

	var pendingWake by remember { mutableStateOf<Job?>(null) }

	fun connect(host: DisplayHost)
	{
		if(LiveStream.shouldReturnToStream())
		{
			Toast.makeText(context, R.string.stream_resume_existing, Toast.LENGTH_SHORT).show()
			LiveStream.bringToFront(context)
			return
		}
		val registeredHost = host.registeredHost ?: return
		com.hdrdualcontroller.app.stream.GamePresetStore(context).applyForLaunch(context, com.hdrdualcontroller.app.stream.PendingGameLaunch.key)
		com.hdrdualcontroller.app.stream.PendingGameLaunch.key = null
		val requested = Preferences(context).videoProfile
		// DUALPLAY: si se pidió HDR y el teléfono no puede, se baja a HEVC SDR y se avisa.
		var profile = HdrSupport.adjust(context, requested)
		if(profile.codec != requested.codec)
			Toast.makeText(context, R.string.stream_hdr_unavailable, Toast.LENGTH_LONG).show()
		profile = com.hdrdualcontroller.app.stream.BitrateAuto.apply(context, profile, away = false) // NIXANI: Auto bitrate
		if(!host.isPS5) // NIXANI v40
			profile = Ps4Caps.apply(profile)
		val connectInfo = ConnectInfo(host.isPS5, host.host, registeredHost.rpRegistKey, registeredHost.rpKey, profile, Preferences(context).dualsenseFeatures,
			Preferences(context).dualsenseFeatures && Preferences(context).hdHaptics)
		homeMusic.stop()
        context.startActivity(Intent(context, StreamActivity::class.java)
			.putExtra(StreamActivity.EXTRA_CONNECT_INFO, connectInfo)
			// DUALPLAY: nombre visible en la pantalla de conexión.
			.putExtra(StreamActivity.EXTRA_CONSOLE_NAME, host.name))
	}

	fun connectRemoteNow(console: PsnRemoteConsole)
	{
		if(LiveStream.shouldReturnToStream())
		{
			Toast.makeText(context, R.string.stream_resume_existing, Toast.LENGTH_SHORT).show()
			LiveStream.bringToFront(context)
			return
		}
		com.hdrdualcontroller.app.stream.GamePresetStore(context).applyForLaunch(context, com.hdrdualcontroller.app.stream.PendingGameLaunch.key)
		com.hdrdualcontroller.app.stream.PendingGameLaunch.key = null
		val requested = Preferences(context).videoProfile
		var profile = HdrSupport.adjust(context, requested)
		if(profile.codec != requested.codec)
			Toast.makeText(context, R.string.stream_hdr_unavailable, Toast.LENGTH_LONG).show()
		profile = com.hdrdualcontroller.app.stream.BitrateAuto.apply(context, profile, away = true, consoleDuid = console.duid)
		if(!console.isPS5)
			profile = Ps4Caps.apply(profile)
		val connectInfo = ConnectInfo(console.isPS5, "PSN", ByteArray(0x10), ByteArray(0x10), profile, Preferences(context).dualsenseFeatures,
			Preferences(context).dualsenseFeatures && Preferences(context).hdHaptics, psnDuid = console.duid)
		homeMusic.stop()
		context.startActivity(Intent(context, StreamActivity::class.java)
			.putExtra(StreamActivity.EXTRA_CONNECT_INFO, connectInfo)
			.putExtra(StreamActivity.EXTRA_CONSOLE_NAME, console.name))
	}

	fun connectRemote(console: PsnRemoteConsole)
	{
		pendingWake?.cancel()
		if(LiveStream.shouldReturnToStream())
		{
			Toast.makeText(context, R.string.stream_resume_existing, Toast.LENGTH_SHORT).show()
			LiveStream.bringToFront(context)
			return
		}
		if(Preferences(context).tryHomeFirst)
		{
			val localHosts = viewModel.displayHosts.value.orEmpty()
			val registeredList = viewModel.registeredHosts.value.orEmpty()
			val local = localHosts.firstOrNull { host ->
				host.isRegistered && host.isPS5 == console.isPS5 && host.host.isNotBlank() &&
					(host.id?.equals(console.duid, true) == true || host.registeredHost?.serverMac?.toString()?.equals(console.duid, true) == true)
			}
			val registered = local?.registeredHost ?: registeredList.firstOrNull { it.target.isPS5 == console.isPS5 && registeredList.count { host -> host.target.isPS5 == console.isPS5 } == 1 }
			val last = registered?.let { com.hdrdualcontroller.app.stream.HomeAddressStore(context).last(it.serverMac.toString()) }
			if(local == null && registered != null && last != null)
			{
				scope.launch {
					val answered = withContext(Dispatchers.IO) {
						com.hdrdualcontroller.app.stream.NetworkCheck.replied(last, console.isPS5)
					}
					if(answered)
						connect(com.hdrdualcontroller.app.common.ManualDisplayHost(registered, com.hdrdualcontroller.app.common.ManualHost(host = last, registeredHost = registered.id)))
					else
						connectRemoteNow(console)
				}
				return
			}
		}
		connectRemoteNow(console)
	}

	fun wakeup(host: DisplayHost)
	{
		val registeredHost = host.registeredHost ?: return
		viewModel.discoveryManager.sendWakeup(host.host, registeredHost.rpRegistKey, registeredHost.target.isPS5)
		Toast.makeText(context, R.string.main_wake_sent, Toast.LENGTH_SHORT).show()
	}

	// Wake a registered sleeping console, then connect only after discovery confirms its identity and readiness.
	fun connectLocal(host: DisplayHost)
	{
		if(LiveStream.shouldReturnToStream() || host.status() != ConsoleStatus.STANDBY || !discoveryActive) {
			pendingWake?.cancel()
			connect(host)
			return
		}
		val mac = host.registeredHost?.serverMac ?: return
		if(pendingWake?.isActive == true) return
		pendingWake = scope.launch {
			wakeup(host)
			repeat(60) {
				delay(500)
				val ready = viewModel.displayHosts.value.orEmpty().firstOrNull {
					it.registeredHost?.serverMac == mac && it.status() == ConsoleStatus.READY
				}
				if(ready != null) {
					connect(ready)
					return@launch
				}
			}
			Toast.makeText(context, "Console did not respond. Check Remote Play settings and try Local again.", Toast.LENGTH_LONG).show()
		}
	}

	fun register(host: DisplayHost)
		= onRegisterHost(host.host, (host as? ManualDisplayHost)?.manualHost?.id)

	// NIXANI v40: automatic (PIN-less) registration through PSN for a discovered console that matches the PSN list.
	var autoRegistName by remember { mutableStateOf<String?>(null) }
	var autoRegistMessage by remember { mutableStateOf<String?>(null) }

	fun autoRegisterTarget(host: DisplayHost): PsnRemoteConsole?
	{
		if(!psnSignedIn || host !is DiscoveredDisplayHost || host.isRegistered)
			return null
		return PinlessRegistration.findMatch(host.name, host.isPS5, psnConsoles)
	}

	fun autoRegister(host: DiscoveredDisplayHost, console: PsnRemoteConsole)
	{
		if(autoRegistName != null)
			return
		val name = host.name ?: host.host
		autoRegistName = name
		scope.launch {
			val result = withContext(Dispatchers.IO) {
				PsnAutoRegister.run(context, console, host.name, host.discoveredHost.hostId, host.isPS5)
			}
			autoRegistName = null
			autoRegistMessage = when(result)
			{
				is PsnAutoRegister.Result.Saved -> context.getString(R.string.ps4pinless_success, result.nickname)
				is PsnAutoRegister.Result.NotMainPs4 -> context.getString(R.string.ps4pinless_not_main_ps4, result.nickname)
				is PsnAutoRegister.Result.WrongConsole -> context.getString(R.string.ps4pinless_wrong_console)
				is PsnAutoRegister.Result.NotSignedIn -> context.getString(R.string.ps4pinless_not_signed_in)
				is PsnAutoRegister.Result.Failed -> context.getString(R.string.ps4pinless_failed, result.reason)
			}
		}
	}

	// PSN DUIDs are not local MACs. Pair only unique name/model candidates for presentation,
	// not authentication. Registered aliases with the same MAC share an identity.
	val orderedHosts = hosts.sortedWith(compareBy<DisplayHost> {
		when(it.status()) {
			ConsoleStatus.READY -> 0
			ConsoleStatus.STANDBY -> 1
			ConsoleStatus.UNKNOWN -> 2
			ConsoleStatus.MANUAL -> 3
		}
	}.thenBy { it.name.orEmpty().lowercase() })
	val visibleRemote = if(psnSignedIn && psnError == null) psnConsoles else emptyList()
	val routeMatches = ConsoleRouteMatcher.match(
		orderedHosts.mapIndexed { index, host ->
			ConsoleRouteMatcher.Local(host.name, host.isPS5,
				host.registeredHost?.let { "registered:" + it.serverMac } ?: "endpoint:$index", host.isRegistered)
		},
		visibleRemote.map { ConsoleRouteMatcher.Remote(it.name, it.isPS5, it.synthetic, it.remotePlayEnabled) }
	)
	val pairedRemote = routeMatches.values.toSet()
    var historyRefresh by remember { mutableStateOf(0) }
    LifecycleResumeEffect(Unit) {
        historyRefresh++
        refreshPsn()
        onPauseOrDispose { pendingWake?.cancel() }
    }
    var recent by remember(psnHistoryAccount) { mutableStateOf<List<RecentGame>>(emptyList()) }
    var historyMessage by remember(psnHistoryAccount) { mutableStateOf<String?>(null) }
    var historyLoading by remember(psnHistoryAccount) { mutableStateOf(false) }
    val historyAccount = psnHistoryAccount
    LaunchedEffect(historyAccount, psnSignedIn, psnLoading, historyRefresh) {
        if (!psnSignedIn || historyAccount == null) {
            recent = emptyList()
            historyMessage = "Sign in to PSN to load account history"
            historyLoading = false
        } else if (!psnLoading) {
            historyLoading = true
            try {
                recent = withContext(Dispatchers.IO) { runCatching { cachedRecent(context, historyAccount) }.getOrDefault(emptyList()) }
                val result = withContext(Dispatchers.IO) {
                    runCatching { loadRecent(context, historyAccount) }
                        .getOrElse { if(it is kotlinx.coroutines.CancellationException) throw it; com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(context, "PSN history load", it); HistoryResult(recent, "PSN history unavailable (" + HomeLaunchPolicy.refreshFailureMessage(it) + ")") }
                }
                recent = result.games
                historyMessage = result.message
                historySynced = withContext(Dispatchers.IO) {
                    runCatching { com.hdrdualcontroller.app.psn.PsnHistoryStore(context).tokens != null }.getOrDefault(false)
                }
            } catch(cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch(error: Throwable) {
                com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(context, "PSN history refresh", error)
                historyMessage = "PSN history unavailable (" + HomeLaunchPolicy.refreshFailureMessage(error) + ")"
            } finally { historyLoading = false }
        }
    }
    val observedGames = orderedHosts.mapNotNull { host ->
        if (!host.isRegistered || host.status() != ConsoleStatus.READY) null else
            (host as? DiscoveredDisplayHost)?.discoveredHost?.runningAppName?.trim()?.takeIf { it.isNotBlank() }?.let {
                RecentGame(it, "", host.isPS5, "", titleId = (host as? DiscoveredDisplayHost)?.discoveredHost?.runningAppTitleid.orEmpty(),
                     locallyDetected = true, lastConsole = host.name.orEmpty())
            }
    }.distinctBy { it.key }
    var localHistory by remember { mutableStateOf<List<RecentGame>>(emptyList()) }
    LaunchedEffect(observedGames) {
        localHistory = withContext(Dispatchers.IO) { com.hdrdualcontroller.app.common.CrashLogger.guardBackground("Local game history", { task, error -> com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(context, task, error) }) { rememberLocalGames(context, observedGames) } ?: emptyList() }
    }
    val games = RecentHistoryPolicy.displayGames(RecentHistoryPolicy.merge(recent, localHistory))
    var appearanceRevision by remember { mutableStateOf(0) }
    androidx.compose.runtime.DisposableEffect(context) {
        val prefs = context.getSharedPreferences(ConsoleAppearanceStore.PREFS, 0)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> appearanceRevision++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val consoleLooks = remember(appearanceRevision, context) { ConsoleAppearanceStore(context) }
    // Cache only explicit model evidence from registered LAN identities; never
    // infer a Pro from a user-assigned nickname or successful 1080p negotiation.
    val discoveredModels = orderedHosts.mapNotNull { host ->
        if(host.isPS5 || !host.isRegistered) null else {
            val reported = (host as? DiscoveredDisplayHost)?.discoveredHost?.hostType
            val model = Ps4HardwareModel.fromReportedType(reported)
            if(model == Ps4HardwareModel.UNKNOWN) null else ConsoleAppearanceStore.localKey(host) to model
        }
    }.distinct()
    LaunchedEffect(discoveredModels) {
        discoveredModels.forEach { (key, model) -> consoleLooks.rememberDetectedPs4Model(key, model) }
    }
    fun hardwareLabel(id: String, ps5: Boolean): String {
        val host = orderedHosts.firstOrNull {
            (it.registeredHost?.serverMac?.toString()?.let { mac -> "lan:$mac" } ?: ("disc:" + (it.id ?: it.host))) == id
        }
        val key = if(host != null) ConsoleAppearanceStore.localKey(host)
            else id.replaceFirst("lan:", "local:").replaceFirst("disc:", "local:")
        val synthetic = visibleRemote.any { it.synthetic && id == "psn:" + it.duid }
        if(synthetic && !ps5) return consoleLooks.hardwareLabel(key, false)
        return consoleLooks.hardwareLabel(key, ps5, (host as? DiscoveredDisplayHost)?.discoveredHost?.hostType)
    }
    var pendingLocalRegister by remember { mutableStateOf<DisplayHost?>(null) }
    val discoveredNicknames = orderedHosts.filter { it is DiscoveredDisplayHost && it.isRegistered }
        .map { ConsoleAppearanceStore.localKey(it) to ConsoleDisplayName.prefer(it.name, it.registeredHost?.serverNickname) }
    LaunchedEffect(discoveredNicknames) {
        discoveredNicknames.forEach { (key, name) -> consoleLooks.rememberDiscoveredNickname(key, name) }
    }
    val mergeLocals = orderedHosts.map { host ->
        val lookName = consoleLooks.displayName(com.hdrdualcontroller.app.common.ConsoleAppearanceStore.localKey(host), ConsoleDisplayName.prefer(host.name, host.registeredHost?.serverNickname))
        HomeConsoleMerge.Local(
            id = host.registeredHost?.serverMac?.toString()?.let { "lan:$it" } ?: ("disc:" + (host.id ?: host.host)),
            hostId = host.id,
            name = lookName.ifBlank { host.name ?: host.host },
            ps5 = host.isPS5,
            registered = host.isRegistered,
            discovered = host is DiscoveredDisplayHost,
            address = host.host.takeIf { it.isNotBlank() },
            ready = host.status() == ConsoleStatus.READY,
            standby = host.status() == ConsoleStatus.STANDBY
        )
    }
    val mergeRemotes = visibleRemote.map { console ->
        HomeConsoleMerge.Remote(console.duid, consoleLooks.displayName(com.hdrdualcontroller.app.common.ConsoleAppearanceStore.psnKey(console.duid), console.name), console.isPS5, console.remotePlayEnabled, console.synthetic)
    }
    val linkPrefs = remember { context.getSharedPreferences("firstSinPrimaryPs4Links", 0) }
    val linkAccount = psnHistoryAccount
    var linkedPrimary by remember(linkAccount) {
        mutableStateOf(linkAccount?.let { linkPrefs.getString(it, null) })
    }
    var linkDialog by remember(linkAccount) { mutableStateOf(false) }
    val primaryRoute = mergeRemotes.singleOrNull { it.synthetic && !it.ps5 && it.remotePlayEnabled }
    val linkCandidates = mergeLocals.filter { !it.ps5 && it.registered }.distinctBy { it.id }
    // A registered primary PS4 has no LAN address while away. Preserve its identity and Away
    // route without pretending Local is reachable, or requiring the user to link it again.
    val linkedOffline = registeredHosts.firstOrNull { !it.target.isPS5 && "lan:${it.serverMac}" == linkedPrimary &&
        mergeLocals.none { local -> local.id == linkedPrimary } }?.let { host ->
        HomeConsoleMerge.Local("lan:${host.serverMac}", host.serverMac.toString(), consoleLooks.displayName("local:${host.serverMac}", host.serverNickname.orEmpty()),
            false, true, false, null, false, false)
    }
    var hiddenConsoles by remember { mutableStateOf(context.getSharedPreferences("homeUi", 0).getStringSet("hiddenConsoles", emptySet())?.toSet() ?: emptySet()) }
    LifecycleResumeEffect(Unit) {
        hiddenConsoles = context.getSharedPreferences("homeUi", 0).getStringSet("hiddenConsoles", emptySet())?.toSet() ?: emptySet()
        onPauseOrDispose { }
    }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var renameConsoleId by remember { mutableStateOf<String?>(null) }
    var deleteConsoleId by remember { mutableStateOf<String?>(null) }
    val mergedCards = HomeConsoleMerge.merge(mergeLocals + listOfNotNull(linkedOffline), mergeRemotes, linkedPrimary)
        .filter { showHidden || it.id !in hiddenConsoles }
    LaunchedEffect(mergedCards.map { it.id to it.name }) {
        ConsoleShortcuts.publish(context, mergedCards.map { it.id to it.name })
    }
    val routeAliases = mergedCards.mapNotNull { card ->
        card.remoteDuid?.let { "psn:$it" }?.takeIf { it != card.id }?.let { it to card.id }
    }.toMap()
    if(linkDialog && linkAccount != null && primaryRoute != null) {
        AlertDialog(
            onDismissRequest = { linkDialog = false },
            title = { Text("Link primary PS4") },
            text = { Column {
                Text("Choose the registered PS4 that is your PSN account's primary PS4. Away always connects to the account's primary PS4. This only combines the Home cards.")
                linkCandidates.forEach { candidate ->
                    TextButton(onClick = {
                        linkPrefs.edit().putString(linkAccount, candidate.id).apply()
                        linkedPrimary = candidate.id
                        linkDialog = false
                    }, modifier = Modifier.dpadTarget()) { Text(candidate.name) }
                }
            } },
            confirmButton = { TextButton(onClick = { linkDialog = false }, modifier = Modifier.dpadTarget()) { Text("Cancel") } }
        )
    }
    val localFirst = true
    var selectedConsoleId by rememberSaveable { mutableStateOf<String?>(null) }
    var consoleDetailId by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler(enabled = consoleDetailId != null) { consoleDetailId = null }
    val unsortedRoutes = mergedCards.map { card ->
        GameRoute(card.id, card.name, card.localEnabled, card.ps5) {
            val host = orderedHosts.firstOrNull { h ->
                (h.registeredHost?.serverMac?.toString()?.let { "lan:$it" } ?: ("disc:" + (h.id ?: h.host))) == card.id
            }
            when {
                host != null && host.isRegistered -> connectLocal(host)
                host != null -> pendingLocalRegister = host
                card.remoteDuid != null -> visibleRemote.firstOrNull { it.duid == card.remoteDuid }?.let { connectRemote(it) }
            }
        }
    }
    var networkLabel by remember { mutableStateOf("Checking network") }
    LaunchedEffect(tv, activeTab, historyRefresh) {
        if(!tv) networkLabel = withContext(Dispatchers.IO) { HomeNetworkStatus.label(context) }
    }
    val gameRoutes = HomeConsolePolicy.sort(
        unsortedRoutes.map { HomeConsolePolicy.Entry(it.id, it.name, it.local, it.ps5) }, localFirst
    ).mapNotNull { entry -> unsortedRoutes.find { it.id == entry.id } }

	LaunchedEffect(tv, homeTabLaidOut, activeTab) {
		if(!HomeLaunchPolicy.canRequestTvFocus(tv, homeTabLaidOut, homeTabLaidOut) || activeTab != 0)
			return@LaunchedEffect
		TvFocusRestore.consume()
		kotlinx.coroutines.delay(32)
		runCatching { homeFocus.requestFocus() }
	}

	AppScaffold(
		title = stringResource(R.string.first_sin_home_title),
		showTopBar = activeTab != 0,
		actions = {
			IconButton(onClick = { viewModel.discoveryManager.active = !discoveryActive },
				modifier = Modifier.dpadTarget(CircleShape)) {
				DrawableIcon(
					if(discoveryActive) R.drawable.ic_discover_on else R.drawable.ic_discover_off,
					stringResource(R.string.action_discover))
			}
            if(activeTab == 0) {
                val profiles = remember { com.hdrdualcontroller.app.common.ProfileStore(context) }
                var profileName by remember { mutableStateOf(profiles.active()) }
                Text(profileName, modifier = Modifier.padding(end = 8.dp).dpadTarget().tvActivate(onClick = {
                    val names = profiles.names()
                    val next = names[(names.indexOf(profileName) + 1).mod(names.size)]
                    profiles.switchTo(next)
                    profileName = next
                }))
                if (dualSenseCard.connected) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DrawableIcon(R.drawable.ic_gamepad, "Controller battery")
                        Text(dualSenseCard.batteryPercent?.let { "$it%" + if(dualSenseCard.charging) " ⚡" else "" } ?: "—")
                    }
                }
                    IconToggleButton(
                    checked = homeMusicEnabled,
                    modifier = Modifier.dpadTarget(CircleShape),
                    onCheckedChange = { enabled ->
                        if(enabled && HomeMusicSettings.uri(context) == null) {
                            homeMusicPicker.launch(arrayOf("audio/*"))
                        } else {
                            HomeMusicSettings.setEnabled(context, enabled)
                            if(!enabled) homeMusic.stop()
                            homeMusicEnabled = HomeMusicSettings.enabled(context)
                        }
                    }
                ) {
                    Icon(
                        painter = androidx.compose.ui.res.painterResource(
                            if(homeMusicEnabled) R.drawable.ic_home_music_on else R.drawable.ic_home_music_off),
                        contentDescription = stringResource(
                            if(homeMusicEnabled) R.string.first_sin_music_turn_off else R.string.first_sin_music_turn_on),
                        tint = if(homeMusicEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
			IconButton(onClick = onOpenSettings, modifier = Modifier.dpadTarget(CircleShape)) {
				DrawableIcon(R.drawable.ic_settings, stringResource(R.string.action_settings))
			}
		}
	) { padding ->
		androidx.compose.foundation.layout.Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(padding)) {
		if(consoleDetailId != null) {
			val detailRoute = gameRoutes.find { it.id == consoleDetailId }
			val detailHost = orderedHosts.firstOrNull { h ->
				(h.registeredHost?.serverMac?.toString()?.let { "lan:$it" } ?: ("disc:" + (h.id ?: h.host))) == consoleDetailId
			}
			val games = RecentHistoryPolicy.displayGames(recent + localHistory)
			ConsoleDetailScreen(
				model = liveConsoleDetail(
					context,
					detailRoute?.name ?: detailHost?.name ?: "Console",
					detailHost?.status() == ConsoleStatus.READY,
					detailRoute?.ps5 ?: detailHost?.isPS5 ?: false,
					detailHost?.host ?: "",
					dualSenseCard.name ?: "No controller",
					if(dualSenseCard.connected) dualSenseCard.transport else "not connected",
					games,
                    hardwareModel = hardwareLabel(consoleDetailId ?: "", detailRoute?.ps5 ?: detailHost?.isPS5 ?: false)),
				onBack = { consoleDetailId = null },
				onPlayLocal = {
					val host = detailHost
					if(host != null && host.isRegistered) connectLocal(host) else detailRoute?.connect?.invoke()
				},
				onPlayAway = {
					val remote = mergedCards.find { it.id == consoleDetailId }?.remoteDuid?.let { duid -> visibleRemote.firstOrNull { it.duid == duid } }
					if(remote != null) connectRemote(remote)
				},
				onPlayGame = { game ->
					com.hdrdualcontroller.app.stream.PendingGameLaunch.key = game.key
					val host = detailHost
					if(host != null && host.isRegistered) connectLocal(host) else detailRoute?.connect?.invoke()
				})
		} else {
		val railFocus = remember { FocusRequester() }
        val selectedConsoleFocus = remember { FocusRequester() }
        val liveChoiceFocus = remember { FocusRequester() }
        val localChoiceFocus = remember { FocusRequester() }
        val awayChoiceFocus = remember { FocusRequester() }
        val detailsChoiceFocus = remember { FocusRequester() }
        val wideHome = tv || androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val selectedHeaderRoute = gameRoutes.find { it.id == (selectedConsoleId?.let { routeAliases[it] ?: it }) } ?: gameRoutes.firstOrNull()
        val selectedHeaderCard = mergedCards.find { it.id == selectedHeaderRoute?.id }
        val downChoice = when {
            selectedHeaderCard?.localEnabled == true && selectedHeaderRoute?.local == true -> localChoiceFocus
            selectedHeaderCard?.awayAvailable == true -> awayChoiceFocus
            selectedHeaderCard?.localEnabled == true -> localChoiceFocus
            selectedHeaderRoute != null -> detailsChoiceFocus
            else -> null
        }
        val homeList = androidx.compose.foundation.lazy.rememberLazyListState()
		if(tv) TvNavRail(
			active = when(activeTab) { 1 -> "controllers"; 2 -> "performance"; else -> "home" },
			onHome = { activeTab = 0 },
			onControllers = { activeTab = 1 },
			onPerformance = { activeTab = 2 },
			onSettings = onOpenSettings,
			railFocus = railFocus,
            onHomeRight = if(activeTab == 0 && gameRoutes.isNotEmpty()) ({
                scope.launch {
                    homeList.scrollToItem(1)
                    kotlinx.coroutines.delay(50)
                    runCatching { selectedConsoleFocus.requestFocus() }
                }
            }) else null)
		Column(Modifier.weight(1f).fillMaxSize()) {
        if(activeTab == 0) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth())
        {
			// Battery is visible in the toolbar; full diagnostics remain available below the consoles.
			val dashboardWidth = if(tv) maxWidth else minOf(maxWidth, 1000.dp)
			val consoleColumns = HomeConsolePolicy.consoleColumns(dashboardWidth.value.toInt(), tv)
			val edgePadding = HomeConsolePolicy.contentPadding(tv).dp
			val gameColumns = HomeConsolePolicy.columns(dashboardWidth.value.toInt(), tv)
			LazyColumn(
                state = homeList,
				modifier = Modifier.align(Alignment.TopCenter).widthIn(max = dashboardWidth).fillMaxSize(),
				contentPadding = PaddingValues(start = edgePadding, end = edgePadding, top = if(tv) 16.dp else 8.dp, bottom = 16.dp),
				verticalArrangement = Arrangement.spacedBy(10.dp)
			) {
				item {
					HomeHeaderBar(
						controller = dualSenseCard,
						musicEnabled = homeMusicEnabled,
						onToggleMusic = {
							if(!homeMusicEnabled && HomeMusicSettings.uri(context) == null) {
								homeMusicPicker.launch(arrayOf("audio/*"))
							} else {
								HomeMusicSettings.setEnabled(context, !homeMusicEnabled)
								if(homeMusicEnabled) homeMusic.stop()
								homeMusicEnabled = HomeMusicSettings.enabled(context)
							}
						},
						onDiscover = { viewModel.discoveryManager.active = !discoveryActive },
						discoveryActive = discoveryActive,
						onOpenLogs = onOpenLogs,
                        onOpenMapping = onOpenMapping, onOpenControllerSettings = onOpenControllerSettings, liveChoiceFocus = liveChoiceFocus, connectionFocus = downChoice)
				}
                if(!tv) item {
                    Text(networkLabel, style = MaterialTheme.typography.labelLarge)
                }
                if (gameRoutes.isNotEmpty()) item {
                    val selectedRoute = gameRoutes.find { it.id == (selectedConsoleId?.let { routeAliases[it] ?: it }) } ?: gameRoutes.first()
                    val carousel = gameRoutes.map { route ->
                        val card = mergedCards.find { it.id == route.id }
                        val lookKey = if(route.id.startsWith("psn:")) route.id else route.id.replace("lan:", "local:").replace("disc:", "local:")
                        val look = consoleLooks.get(lookKey)
                        HomeCarouselItem(
                            id = route.id,
                            name = route.name,
                            ps5 = route.ps5,
                            localAvailable = card?.localEnabled == true,
                            awayAvailable = card?.awayAvailable == true,
                            accent = (look.accentArgb ?: 0xFFFFC857.toInt()).toComposeColor(),
                            status = card?.localStatusLine() ?: if(route.local) "Local console" else "PSN · Away",
                            notRegistered = card?.notRegistered == true,
                            localHint = card?.localDisabledReason(),
                            hardwareModel = hardwareLabel(route.id, route.ps5),
                            artworkPs5 = when(look.artwork) {
                                com.hdrdualcontroller.app.common.ConsoleAppearance.ARTWORK_PS5 -> true
                                com.hdrdualcontroller.app.common.ConsoleAppearance.ARTWORK_PS4 -> false
                                else -> route.ps5
                            }
                        )
                    }
                    val selectedItem = carousel.find { it.id == selectedRoute.id }
                    val selectedCard = mergedCards.find { it.id == selectedRoute.id }
                    val connectBar: @Composable () -> Unit = {
                    ConsoleConnectBar(selectedItem, television = wideHome, detailsFocus = detailsChoiceFocus, localFocus = localChoiceFocus, awayFocus = awayChoiceFocus, upFocus = if(wideHome) liveChoiceFocus else null, onDetails = { consoleDetailId = selectedRoute.id }, onLocal = {
                        val host = orderedHosts.firstOrNull { h ->
                            (h.registeredHost?.serverMac?.toString()?.let { "lan:$it" } ?: ("disc:" + (h.id ?: h.host))) == selectedRoute.id
                        }
                        when {
                            host != null && host.isRegistered -> connectLocal(host)
                            host != null -> pendingLocalRegister = host
                            else -> selectedRoute.connect()
                        }
                    }, onAway = {
                        val remote = selectedCard?.remoteDuid?.let { duid -> visibleRemote.firstOrNull { it.duid == duid } }
                        if(remote != null) connectRemote(remote)
                    })
                    }
                    if(wideHome) connectBar()
                    ConsoleCarousel(carousel, selectedRoute.id, onSelect = { selectedConsoleId = it.id }, onAdd = { fabExpanded = true }, television = tv, railFocus = if(tv) railFocus else null,
                        selectedFocus = if(tv) selectedConsoleFocus else null,
                        onOpenChoice = { item ->
                            selectedConsoleId = item.id
                            scope.launch {
                                kotlinx.coroutines.delay(40)
                                runCatching { (if(item.localAvailable) localChoiceFocus else if(item.awayAvailable) awayChoiceFocus else detailsChoiceFocus).requestFocus() }
                            }
                        })
                    if(hiddenConsoles.isNotEmpty())
                        TextButton(onClick = { showHidden = !showHidden }, modifier = Modifier.dpadTarget()) {
                            Text(if(showHidden) "Hide hidden consoles" else "Show hidden consoles")
                        }
                    if(!wideHome) connectBar()
                    if(tv) OutlinedButton(onClick = { fabExpanded = true },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()) { Text("Add console") }
                    if(linkAccount != null && primaryRoute != null && selectedCard != null && selectedCard.remoteDuid == primaryRoute.duid) {
                        if(selectedCard.id == linkedPrimary) {
                            TextButton(onClick = {
                                linkPrefs.edit().remove(linkAccount).apply()
                                linkedPrimary = null
                            }, modifier = Modifier.dpadTarget()) { Text("Unlink primary PS4") }
                        } else if(linkCandidates.isNotEmpty()) {
                            TextButton(onClick = { linkDialog = true }, modifier = Modifier.dpadTarget()) { Text("Link to registered PS4") }
                        }
                    }
                }

				if(fabExpanded) item {
					AddConsoleMenu(expanded = true, onToggle = { fabExpanded = false },
						onAddManual = { fabExpanded = false; onAddManual() },
						onRegister = { fabExpanded = false; onRegister() })
				}
				if(orderedHosts.isEmpty() && visibleRemote.isEmpty()) item {
					PsnMessage(stringResource(R.string.main_empty_body))
                    OutlinedButton(onClick = { fabExpanded = true }, modifier = Modifier.dpadTarget()) { Text("Add console") }
				}
				if(!psnSignedIn && !psnLoading) item { PsnSignInCard(psnError, onPsnLogin) }
				if(psnError != null && !psnLoading) item { PsnMessage(stringResource(R.string.nixani_psn_error, psnError ?: "")) }

                item {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        val historyRefreshing = historyLoading || psnLoading
                        val needsSignIn = RecentHistoryPolicy.refreshNeedsSignIn(psnSignedIn, hasRefreshToken, historyMessage)
                        val statusLine = RecentHistoryPolicy.statusLine(
                            psnSignedIn, hasRefreshToken, historySynced, historyMessage, games.size)
                        var recentMenu by remember { mutableStateOf(false) }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Recently Played", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                            Box {
                                IconButton(onClick = { recentMenu = true }, modifier = Modifier.dpadTarget(CircleShape)) {
                                    DrawableIcon(R.drawable.ic_overflow, "Recently Played actions")
                                }
                                DropdownMenu(expanded = recentMenu, onDismissRequest = { recentMenu = false }) {
                                    DropdownMenuItem(text = { Text(if (historyRefreshing) "Refreshing…" else "Refresh") }, onClick = {
                                        recentMenu = false
                                        if (!historyRefreshing) {
                                            if (needsSignIn) onPsnLogin()
                                            else if (!psnSignedIn) refreshPsn() else historyRefresh++
                                        }
                                    }, modifier = Modifier.dpadTarget())
                                    DropdownMenuItem(text = { Text(if (psnSignedIn) "Re-sign in" else "Sign in") }, onClick = {
                                        recentMenu = false
                                        onPsnLogin()
                                    }, modifier = Modifier.dpadTarget())
                                    DropdownMenuItem(text = { Text("Sync PSN game history") }, onClick = {
                                        recentMenu = false
                                        if (psnSignedIn) onSyncPsnHistory() else onPsnLogin()
                                    }, modifier = Modifier.dpadTarget())

                                }
                            }
                        }
                        if (historyLoading || psnLoading) Text("Refreshing PSN history…", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary)
                        else statusLine?.let { message ->
                            val error = RecentHistoryPolicy.signInExpired(message) || !psnSignedIn ||
                                message.contains("unavailable", ignoreCase = true) || message.contains("HTTP") ||
                                RecentHistoryPolicy.permissionDenied(message)
                            Text(message, style = MaterialTheme.typography.bodySmall,
                                color = if(error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (games.isEmpty() && !historyLoading && !psnLoading) {
                            Text("No titles detected yet. Start a game on a registered local console or refresh your PSN history.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                val gameRows = if(games.isEmpty()) 0 else (games.size + gameColumns - 1) / gameColumns
                items(gameRows, key = { row -> games.getOrNull(row * gameColumns)?.key ?: "recent-$row" }) { row ->
                    Row(Modifier.fillMaxWidth()) {
                        for(column in 0 until gameColumns) {
                            val game = games.getOrNull(row * gameColumns + column)
                            if(game != null) androidx.compose.runtime.key(game.key) { RecentTile(game, gameRoutes, Modifier.weight(1f), routeAliases) }
                            else androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                        }
                    }
                }

                if(!wideHome) item {
					HomeLiveControllerCard(dualSenseCard, onOpenMapping, onOpenControllerSettings)
				}
			}
        }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp)
                .then(if(tv) Modifier.onPreviewKeyEvent { event ->
                    if(event.type == androidx.compose.ui.input.key.KeyEventType.KeyDown &&
                        event.key == androidx.compose.ui.input.key.Key.DirectionLeft) {
                        runCatching { railFocus.requestFocus() }
                        true
                    } else false
                } else Modifier),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if(activeTab == 1) {
                    Text(stringResource(R.string.first_sin_controller_details), style = MaterialTheme.typography.headlineSmall)
                    DualSenseStatusCard(dualSenseCard, Modifier.fillMaxWidth().height(DualSenseCardHeight))
                    com.hdrdualcontroller.app.ui.settings.HomeLiveMappingPanel()
                    DualSenseDiagnosticsContent(dualSenseCard)
                    Button(onClick = onOpenMapping, modifier = Modifier.dpadTarget()) { Text("DualSense Live remapping") }
                    Button(onClick = onOpenControllerSettings, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.settings_section_controller)) }
                } else {
                    Text(stringResource(R.string.first_sin_tab_performance), style = MaterialTheme.typography.headlineSmall)
                    Text("Live network, video and audio measurements appear in the in-game Status overlay. Review saved session logs here.")
                    FilledTonalButton(onClick = onOpenLogs, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).dpadTarget()) { Text("Session Logs") }
                    Text("Streaming and video options live in Settings so they are not duplicated here.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if(!tv) HomeBottomBar(
            activeTab = activeTab,
            homeFocus = homeFocus,
            onHome = { activeTab = 0 },
            onController = { activeTab = 1 },
            onPerformance = { activeTab = 2 },
            onSettings = onOpenSettings,
            onHomeLaidOut = { homeTabLaidOut = it })
        else LaunchedEffect(Unit) { homeTabLaidOut = true }


        }
		}
		}
	}

	autoRegistName?.let { name ->
		AlertDialog(
			onDismissRequest = {},
			title = { Text(stringResource(R.string.ps4pinless_registering_title, name)) },
			text = {
				Row(verticalAlignment = Alignment.CenterVertically) {
					CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
					Text(stringResource(R.string.ps4pinless_registering_body), modifier = Modifier.padding(start = 16.dp))
				}
			},
			confirmButton = {},
			dismissButton = {
				TextButton(onClick = { PsnAutoRegister.cancel() }, modifier = Modifier.dpadTarget()) { Text(stringResource(android.R.string.cancel)) }
			})
	}

	autoRegistMessage?.let { message ->
		AlertDialog(
			onDismissRequest = { autoRegistMessage = null },
			text = { Text(message) },
			confirmButton = { TextButton(onClick = { autoRegistMessage = null }, modifier = Modifier.dpadTarget()) { Text(stringResource(android.R.string.ok)) } })
	}

	pendingLocalRegister?.let { host ->
		val autoTarget = autoRegisterTarget(host)
		AlertDialog(
			onDismissRequest = { pendingLocalRegister = null },
			title = { Text("Register ${host.name ?: host.host}") },
			text = { Text("This console is on the local network at ${host.host} and is not registered yet.") },
			confirmButton = {
				Column {
					if(autoTarget != null)
						TextButton(onClick = {
							pendingLocalRegister = null
							autoRegister(host as DiscoveredDisplayHost, autoTarget)
						}, modifier = Modifier.dpadTarget()) { Text("Register automatically (no PIN)") }
					TextButton(onClick = {
						pendingLocalRegister = null
						register(host)
					}, modifier = Modifier.dpadTarget()) { Text("Register with PIN") }
				}
			},
			dismissButton = { TextButton(onClick = { pendingLocalRegister = null }, modifier = Modifier.dpadTarget()) { Text(stringResource(android.R.string.cancel)) } })
	}

	renameConsoleId?.let { id ->
		val card = mergedCards.find { it.id == id }
		val lookKey = if(id.startsWith("psn:")) id else id.replace("lan:", "local:").replace("disc:", "local:")
		var name by remember(id) { mutableStateOf(consoleLooks.get(lookKey).displayName ?: card?.name.orEmpty()) }
		AlertDialog(
			onDismissRequest = { renameConsoleId = null },
			title = { Text("Rename console") },
			text = { androidx.compose.material3.OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true, modifier = Modifier.dpadTarget()) },
			confirmButton = {
				TextButton(onClick = {
					val current = consoleLooks.get(lookKey)
					consoleLooks.put(lookKey, current.copy(displayName = name.trim().ifBlank { null }))
					renameConsoleId = null
				}, modifier = Modifier.dpadTarget()) { Text("Save") }
			},
			dismissButton = { TextButton(onClick = { renameConsoleId = null }, modifier = Modifier.dpadTarget()) { Text("Cancel") } })
	}
	deleteConsoleId?.let { id ->
		AlertDialog(
			onDismissRequest = { deleteConsoleId = null },
			title = { Text("Delete console") },
			text = { Text("Delete this console from First Sin? A discovered console that is not saved is hidden instead.") },
			confirmButton = {
				TextButton(onClick = {
					val host = orderedHosts.firstOrNull { h ->
						(h.registeredHost?.serverMac?.toString()?.let { "lan:$it" } ?: ("disc:" + (h.id ?: h.host))) == id
					}
					when {
						host is ManualDisplayHost -> viewModel.deleteManualHost(host.manualHost)
						host?.registeredHost != null -> viewModel.deleteRegisteredHost(host.registeredHost!!)
						else -> {
							hiddenConsoles = hiddenConsoles + id
							context.getSharedPreferences("homeUi", 0).edit().putStringSet("hiddenConsoles", hiddenConsoles).apply()
						}
					}
					deleteConsoleId = null
				}, modifier = Modifier.dpadTarget()) { Text("Delete") }
			},
			dismissButton = { TextButton(onClick = { deleteConsoleId = null }, modifier = Modifier.dpadTarget()) { Text("Cancel") } })
	}

	hostToDelete?.let { host ->
		AlertDialog(
			onDismissRequest = { hostToDelete = null },
			text = { Text(stringResource(R.string.alert_message_delete_manual_host, host.manualHost.host)) },
			confirmButton = {
				TextButton(onClick = { hostToDelete = null; viewModel.deleteManualHost(host.manualHost) }, modifier = Modifier.dpadTarget()) {
					Text(stringResource(R.string.action_delete))
				}
			},
			dismissButton = {
				TextButton(onClick = { hostToDelete = null }, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.action_keep)) }
			})
	}
}

@Composable
internal fun HomeHeaderBar(
	controller: com.hdrdualcontroller.app.dualsense.DualSenseCardMonitor.State,
	musicEnabled: Boolean,
	onToggleMusic: () -> Unit,
	onDiscover: () -> Unit,
	discoveryActive: Boolean,
	onOpenLogs: () -> Unit,
    onOpenMapping: () -> Unit = {},
    onOpenControllerSettings: () -> Unit = {},
    liveChoiceFocus: FocusRequester? = null,
    connectionFocus: FocusRequester? = null
)
{
    val tv = rememberTelevision()
    val wideHome = tv || androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    if(wideHome) {
        val musicFocus = remember { FocusRequester() }
        val logFocus = remember { FocusRequester() }
        val liveFocus = liveChoiceFocus ?: remember { FocusRequester() }
        val diagnosticFocus = remember { FocusRequester() }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconToggleButton(checked = musicEnabled, onCheckedChange = { onToggleMusic() },
                modifier = Modifier.focusRequester(musicFocus).focusProperties { right = logFocus }
                    .tvConfirm(onClick = onToggleMusic).dpadTarget(CircleShape)) {
                Icon(painter = androidx.compose.ui.res.painterResource(if(musicEnabled) R.drawable.ic_home_music_on else R.drawable.ic_home_music_off), contentDescription = stringResource(if(musicEnabled) R.string.first_sin_music_turn_off else R.string.first_sin_music_turn_on))
            }
            if(!tv) IconButton(onClick = onDiscover, modifier = Modifier.dpadTarget(CircleShape)) {
                DrawableIcon(if(discoveryActive) R.drawable.ic_discover_on else R.drawable.ic_discover_off, stringResource(R.string.action_discover))
            }
            IconButton(onClick = onOpenLogs, modifier = Modifier.focusRequester(logFocus).focusProperties { left = musicFocus; right = liveFocus }.tvConfirm(onClick = onOpenLogs).dpadTarget(CircleShape)) {
                DrawableIcon(R.drawable.ic_log, stringResource(R.string.preferences_logs_title))
            }
            HomeLiveControllerCard(controller, onOpenMapping, onOpenControllerSettings, Modifier.weight(1f), logFocus, liveFocus, diagnosticFocus, connectionFocus, singleRow = true)
        }
        return
    }
	Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        if(!tv) {
		Image(
			painter = androidx.compose.ui.res.painterResource(R.drawable.first_sin_art),
			contentDescription = null,
			modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)))
		Text(stringResource(R.string.first_sin_home_title), style = MaterialTheme.typography.titleLarge,
			fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
			modifier = Modifier.padding(start = 10.dp).weight(1f))
        }
		IconButton(onClick = onOpenLogs, modifier = Modifier.tvConfirm(onClick = onOpenLogs).dpadTarget(CircleShape)) {
			DrawableIcon(R.drawable.ic_log, stringResource(R.string.preferences_logs_title))
		}
        if(tv) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        else {
		IconButton(onClick = onDiscover, modifier = Modifier.dpadTarget(CircleShape)) {
			DrawableIcon(if(discoveryActive) R.drawable.ic_discover_on else R.drawable.ic_discover_off,
				stringResource(R.string.action_discover))
		}
        }
		IconToggleButton(checked = musicEnabled, onCheckedChange = { onToggleMusic() },
			modifier = Modifier.dpadTarget(CircleShape)) {
			Icon(
				painter = androidx.compose.ui.res.painterResource(
					if(musicEnabled) R.drawable.ic_home_music_on else R.drawable.ic_home_music_off),
				contentDescription = stringResource(
					if(musicEnabled) R.string.first_sin_music_turn_off else R.string.first_sin_music_turn_on),
				tint = if(musicEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
		}
        if(!tv) {
		Box(Modifier.padding(horizontal = 6.dp).size(width = 1.dp, height = 18.dp).background(MaterialTheme.colorScheme.outlineVariant))
		Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, end = 4.dp)) {
			DrawableIcon(R.drawable.ic_gamepad, "Controller battery")
			Text(if(controller.connected) controller.batteryPercent?.let { "$it%" + if(controller.charging) " ⚡" else "" } ?: "—" else "—",
				style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 4.dp))
		}
        }

	}
	Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun HomeConsoleLegend(routes: List<GameRoute>, onSelect: (GameRoute) -> Unit)
{
	FlowRow(
		Modifier.fillMaxWidth()
			.border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50))
			.padding(horizontal = 10.dp, vertical = 8.dp),
		horizontalArrangement = Arrangement.spacedBy(8.dp),
		verticalArrangement = Arrangement.spacedBy(6.dp)
	) {
		routes.forEachIndexed { index, route ->
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
				modifier = Modifier.heightIn(min = 40.dp).dpadTarget(RoundedCornerShape(50)).tvActivate { onSelect(route) }.padding(horizontal = 4.dp)) {
				Box(Modifier.size(22.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
					Text("${index + 1}", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelMedium)
				}
				Text(route.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
			}
		}
	}
}

@Composable
private fun HomeBottomBar(
	activeTab: Int,
	homeFocus: FocusRequester,
	onHome: () -> Unit,
	onController: () -> Unit,
	onPerformance: () -> Unit,
	onSettings: () -> Unit,
	onHomeLaidOut: (Boolean) -> Unit
)
{
	Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) {
		Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
		Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
			HomeTab("Home", R.drawable.ic_console_simple, activeTab == 0,
				Modifier.focusRequester(homeFocus).onGloballyPositioned { coords ->
					onHomeLaidOut(coords.isAttached && coords.size.width > 0 && coords.size.height > 0)
				}, onHome)
			HomeTab("Pad", R.drawable.ic_gamepad, activeTab == 1, Modifier, onController)
			HomeTab("Stats", R.drawable.ic_resolution, activeTab == 2, Modifier, onPerformance)
			HomeTab(stringResource(R.string.title_settings), R.drawable.ic_settings, false, Modifier, onSettings)
		}
	}
}

@Composable
private fun HomeTab(label: String, icon: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit)
{
	val tint = if(selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
	Column(
		modifier.tvActivate(onClick = onClick).dpadTarget(RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
		horizontalAlignment = Alignment.CenterHorizontally
	) {
		Icon(androidx.compose.ui.res.painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
		Text(label, color = tint, style = MaterialTheme.typography.labelMedium, maxLines = 1)
		Box(Modifier.padding(top = 3.dp).size(width = 18.dp, height = 2.dp)
			.background(if(selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(50)))
	}
}

@Composable
private fun AddConsoleMenu(expanded: Boolean, onToggle: () -> Unit, onAddManual: () -> Unit, onRegister: () -> Unit)
{
	Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp))
	{
		if(expanded)
		{
			ExtendedFloatingActionButton(
				onClick = onAddManual,
				modifier = Modifier.dpadTarget(),
				containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
				contentColor = MaterialTheme.colorScheme.onSurface,
				icon = { DrawableIcon(R.drawable.ic_add_manual, null) },
				text = { Text(stringResource(R.string.action_add_manual)) })
			ExtendedFloatingActionButton(
				onClick = onRegister,
				modifier = Modifier.dpadTarget(),
				containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
				contentColor = MaterialTheme.colorScheme.onSurface,
				icon = { DrawableIcon(R.drawable.ic_register, null) },
				text = { Text(stringResource(R.string.action_register)) })
		}
		if(!expanded)
			OutlinedButton(onClick = onToggle, modifier = Modifier.heightIn(min = 48.dp).dpadTarget()) {
				DrawableIcon(R.drawable.ic_add, null)
				Text(stringResource(R.string.main_add_console), modifier = Modifier.padding(start = 8.dp))
			}
		else
			TextButton(onClick = onToggle, modifier = Modifier.dpadTarget()) { Text(stringResource(android.R.string.cancel)) }
	}
}

@Composable
private fun EmptyState(discoveryActive: Boolean, onRegister: () -> Unit, onAddManual: () -> Unit, onAwayFromHome: () -> Unit)
{
	Column(
		Modifier.fillMaxSize().padding(horizontal = 32.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.Center
	) {
		Box(
			Modifier.size(96.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
			contentAlignment = Alignment.Center
		) {
			Icon(
				androidx.compose.ui.res.painterResource(R.drawable.ic_gamepad), contentDescription = null,
				tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(48.dp))
		}
		Text(
			stringResource(R.string.main_empty_title),
			style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
			modifier = Modifier.padding(top = 24.dp))
		Text(
			stringResource(R.string.main_empty_body),
			style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
			textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
		Text(
			stringResource(if(discoveryActive) R.string.main_empty_searching else R.string.main_empty_discovery_off),
			style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
			textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
		Button(onClick = onRegister, modifier = Modifier.padding(top = 24.dp).heightIn(min = 48.dp).dpadTarget()) {
			Text(stringResource(R.string.action_register))
		}
		OutlinedButton(onClick = onAddManual, modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp).dpadTarget()) {
			Text(stringResource(R.string.action_add_manual))
		}
		// NIXANI
		TextButton(onClick = onAwayFromHome, modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp).dpadTarget()) {
			Text(stringResource(R.string.nixani_psn_away_button))
		}
	}
}

@Composable
private fun HostCard(
	host: DisplayHost,
	onPlay: () -> Unit,
	onWakeup: () -> Unit,
	onRegister: () -> Unit,
	onAutoRegister: (() -> Unit)? = null,
	onEdit: () -> Unit,
	onDelete: () -> Unit,
	onAway: (() -> Unit)? = null
)
{
	val registered = host.isRegistered
	val canEditDelete = host is ManualDisplayHost
	val status = host.status()
	var menuOpen by remember(host) { mutableStateOf(false) }

	val look = com.hdrdualcontroller.app.common.ConsoleAppearanceStore(androidx.compose.ui.platform.LocalContext.current)
		.get(com.hdrdualcontroller.app.common.ConsoleAppearanceStore.localKey(host))
	val title = ConsoleDisplayName.prefer(look.displayName, host.name ?: host.host)
	val accent = look.accentArgb?.let { androidx.compose.ui.graphics.Color(it) } ?: MaterialTheme.colorScheme.primary
	val appName = (host as? DiscoveredDisplayHost)?.discoveredHost?.runningAppName

	Card(
		Modifier.fillMaxWidth().dpadTarget(RoundedCornerShape(24.dp), includeChildren = true),
		shape = RoundedCornerShape(24.dp),
		colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
	) {
		Column(Modifier.padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 16.dp))
		{
			Row(verticalAlignment = Alignment.CenterVertically)
			{
				Box(
					Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
					contentAlignment = Alignment.Center
				) {
					Icon(
						androidx.compose.ui.res.painterResource(R.drawable.ic_gamepad), contentDescription = null,
						tint = accent, modifier = Modifier.size(26.dp))
				}
				Column(Modifier.weight(1f).padding(start = 16.dp))
				{
					Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
					Text(
						stringResource(R.string.main_console_subtitle, ConsoleAppearanceStore(androidx.compose.ui.platform.LocalContext.current)
                            .hardwareLabel(ConsoleAppearanceStore.localKey(host), host.isPS5, (host as? DiscoveredDisplayHost)?.discoveredHost?.hostType), host.host),
						style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
				Box {
					IconButton(onClick = { menuOpen = true }, modifier = Modifier.dpadTarget(CircleShape)) {
						DrawableIcon(R.drawable.ic_overflow, stringResource(R.string.action_more))
					}
					DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
						if(registered)
							DropdownMenuItem(
								text = { Text(stringResource(R.string.action_wakeup)) },
								onClick = { menuOpen = false; onWakeup() },
								modifier = Modifier.dpadTarget())
						if(canEditDelete)
						{
							DropdownMenuItem(
								text = { Text(stringResource(R.string.action_edit)) },
								onClick = { menuOpen = false; onEdit() },
								modifier = Modifier.dpadTarget())
							DropdownMenuItem(
								text = { Text(stringResource(R.string.action_delete)) },
								onClick = { menuOpen = false; onDelete() },
								modifier = Modifier.dpadTarget())
						}
					}
				}
			}

			Row(
				Modifier.padding(top = 12.dp, end = 12.dp),
				verticalAlignment = Alignment.CenterVertically,
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				StatusChip(status)
				if(!registered)
					Text(
						stringResource(R.string.status_unregistered),
						style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
			}

			if(appName != null)
				Text(
					stringResource(R.string.main_playing_now, appName),
					style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
					maxLines = 1, overflow = TextOverflow.Ellipsis,
					modifier = Modifier.padding(top = 8.dp, end = 12.dp))

			Row(
				Modifier.fillMaxWidth().padding(top = 16.dp, end = 12.dp),
				horizontalArrangement = Arrangement.spacedBy(8.dp)
			) {
				if(!registered && onAutoRegister != null)
				{
					// NIXANI v40: no-PIN registration through PSN first, the PIN flow stays as the fallback
					Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
						Button(onClick = onAutoRegister, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()) {
							Text(stringResource(R.string.ps4pinless_register_auto))
						}
						OutlinedButton(onClick = onRegister, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()) {
							Text(stringResource(R.string.ps4pinless_register_pin))
						}
					}
				}
				else if(!registered)
					Button(onClick = onRegister, modifier = Modifier.weight(1f).heightIn(min = 48.dp).dpadTarget()) {
						Text(stringResource(R.string.action_register))
					}
				else
				{
					Button(onClick = onPlay, modifier = Modifier.weight(1f).heightIn(min = 48.dp).dpadTarget(),
						contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
						Text(stringResource(if(host is DiscoveredDisplayHost) R.string.first_sin_local else R.string.first_sin_direct))
					}
					OutlinedButton(onClick = { onAway?.invoke() }, enabled = onAway != null,
						modifier = Modifier.weight(1f).heightIn(min = 48.dp).dpadTarget(),
						contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
						Text(stringResource(R.string.first_sin_away))
					}
				}
			}
			if(registered && onAway != null) Text(stringResource(R.string.first_sin_name_match),
				style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.padding(top = 6.dp, end = 12.dp))
		}
	}
}

@Composable
private fun StatusChip(status: ConsoleStatus)
{
	Row(
		Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp),
		verticalAlignment = Alignment.CenterVertically
	) {
		Box(Modifier.size(8.dp).background(status.color, CircleShape))
		Text(
			stringResource(status.label),
			style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface,
			modifier = Modifier.padding(start = 6.dp))
	}
}

// ---- NIXANI: away-from-home (PSN) section ----

@Composable
private fun PsnSectionHeader(loading: Boolean, onRefresh: () -> Unit)
{
	Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically)
	{
		Column(Modifier.weight(1f))
		{
			Text(stringResource(R.string.nixani_psn_section_title), style = MaterialTheme.typography.titleMedium)
			Text(
				stringResource(R.string.nixani_psn_section_subtitle),
				style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
		}
		if(loading)
			CircularProgressIndicator(Modifier.size(24.dp).padding(end = 4.dp), strokeWidth = 2.dp)
		TextButton(onClick = { if(!loading) onRefresh() },
			modifier = Modifier.alpha(if(loading) 0.55f else 1f).dpadTarget()) {
			Text(stringResource(R.string.nixani_psn_refresh))
		}
	}
}

@Composable
private fun PsnMessage(text: String)
{
	Text(
		text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
		modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp))
}

@Composable
private fun PsnSignInCard(error: String?, onPsnLogin: () -> Unit)
{
	Card(
		Modifier.fillMaxWidth().dpadTarget(RoundedCornerShape(24.dp), includeChildren = true),
		shape = RoundedCornerShape(24.dp),
		colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
	) {
		Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp))
		{
			Text(stringResource(R.string.nixani_psn_sign_in_body), style = MaterialTheme.typography.bodyMedium)
			if(error != null)
				Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
			Button(onClick = onPsnLogin, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget()) {
				Text(stringResource(R.string.psn_sign_in))
			}
		}
	}
}

@Composable
private fun PsnConsoleCard(console: PsnRemoteConsole, onPlay: () -> Unit)
{
	val look = com.hdrdualcontroller.app.common.ConsoleAppearanceStore(androidx.compose.ui.platform.LocalContext.current)
		.get(com.hdrdualcontroller.app.common.ConsoleAppearanceStore.psnKey(console.duid))
	val title = ConsoleDisplayName.prefer(look.displayName, console.name)
	val accent = look.accentArgb?.let { androidx.compose.ui.graphics.Color(it) } ?: MaterialTheme.colorScheme.primary
	Card(
		Modifier.fillMaxWidth().dpadTarget(RoundedCornerShape(24.dp), includeChildren = true),
		shape = RoundedCornerShape(24.dp),
		colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
	) {
		Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp))
		{
			Row(verticalAlignment = Alignment.CenterVertically)
			{
				Box(
					Modifier.size(48.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
					contentAlignment = Alignment.Center
				) {
					Icon(
						androidx.compose.ui.res.painterResource(R.drawable.ic_gamepad), contentDescription = null,
						tint = accent, modifier = Modifier.size(26.dp))
				}
				Column(Modifier.weight(1f).padding(start = 16.dp))
				{
					Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
					Text(
						stringResource(R.string.nixani_psn_console_subtitle, if(console.synthetic) "PS4" else
                            ConsoleAppearanceStore(androidx.compose.ui.platform.LocalContext.current)
                                .hardwareLabel(ConsoleAppearanceStore.psnKey(console.duid), console.isPS5)),
						style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
			}
			Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
				Box(Modifier.size(8.dp).background(if(console.remotePlayEnabled) MaterialTheme.colorScheme.primary else DualPlayColors.Off, CircleShape))
				Text(if(console.remotePlayEnabled) "PSN configured · availability unverified" else "Remote Play disabled", modifier = Modifier.padding(start = 6.dp), style = MaterialTheme.typography.labelMedium)
			}
			if(console.synthetic) // NIXANI v40
				Text(
					stringResource(R.string.ps4pinless_main_ps4_hint),
					style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.padding(top = 8.dp))
			if(!console.remotePlayEnabled)
				Text(
					stringResource(R.string.nixani_psn_remote_play_off),
					style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.padding(top = 8.dp))
			Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				OutlinedButton(onClick = {}, enabled = false, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
					contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
					Text(stringResource(R.string.first_sin_local))
				}
				Button(onClick = onPlay, modifier = Modifier.weight(1f).heightIn(min = 48.dp).dpadTarget(),
					contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)) {
					Text(stringResource(R.string.first_sin_away))
				}
			}
		}
	}
}

