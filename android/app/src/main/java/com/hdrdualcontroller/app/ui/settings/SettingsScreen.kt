// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import com.hdrdualcontroller.app.ui.horizontalRowFocus
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Card
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.input.VibrationTest
import com.hdrdualcontroller.app.dualsense.TriggerTest
import com.hdrdualcontroller.app.common.exportAndShareAllSettings
import com.hdrdualcontroller.app.common.ext.viewModelFactory
import com.hdrdualcontroller.app.common.getDatabase
import com.hdrdualcontroller.app.common.importSettingsFromUri
import com.hdrdualcontroller.app.psn.PsnAccountStore
import com.hdrdualcontroller.app.settings.SettingsViewModel
import com.hdrdualcontroller.app.ui.AppScaffold
import com.hdrdualcontroller.app.ui.main.HomeMusicSettings
import com.hdrdualcontroller.app.ui.DrawableIcon
import com.hdrdualcontroller.app.stream.StreamOverlayMode
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.tvConfirm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.hdrdualcontroller.app.ui.rememberTelevision
import com.hdrdualcontroller.app.stream.BreakReminderPolicy

private tailrec fun Context.findActivity(): Activity? = when(this)
{
	is Activity -> this
	is ContextWrapper -> baseContext.findActivity()
	else -> null
}

enum class SettingsCategory(@StringRes val title: Int, @DrawableRes val icon: Int) {
    STREAMING(R.string.settings_section_streaming, R.drawable.ic_discover_on),
    CONNECTION(R.string.settings_section_connection, R.drawable.ic_discover_on),
    VIDEO(R.string.settings_section_video, R.drawable.ic_resolution),
    AUDIO(R.string.settings_section_audio, R.drawable.ic_headphones),
    CONTROLLER(R.string.settings_section_controller, R.drawable.ic_gamepad),
    SYNC(R.string.settings_section_universal_sync, R.drawable.ic_discover_on),
    APPEARANCE(R.string.settings_section_appearance, R.drawable.ic_settings),
    CONSOLE(R.string.settings_section_console_setup, R.drawable.ic_gamepad),
    ACCOUNT(R.string.psn_account_title, R.drawable.ic_psn_id),
    DEVELOPER(R.string.developer_category_title, R.drawable.ic_motion)
}

@Composable
fun SettingsShortcutTile(@DrawableRes icon: Int, @StringRes label: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(onClick = onClick, modifier = modifier.heightIn(min = 88.dp).dpadTarget()) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.Start) {
            DrawableIcon(icon, null)
            Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SettingsScreen(
	onBack: () -> Unit,
	onOpenRegisteredHosts: () -> Unit,
	onOpenLogs: () -> Unit,
	onOpenButtonMapping: () -> Unit,
	onPsnLogin: () -> Unit,
	onOpenDualSenseSpike: () -> Unit,
	onOpenBluetoothSpike: () -> Unit,
	onOpenMotionSpike: () -> Unit,
	initialCategory: SettingsCategory? = null
)
{
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val viewModel: SettingsViewModel = viewModel(factory = viewModelFactory { SettingsViewModel(getDatabase(context), Preferences(context)) })
	val prefs = viewModel.preferences
	val psnStore = remember { PsnAccountStore(context) }

	var homeMusicEnabled by remember { mutableStateOf(HomeMusicSettings.enabled(context)) }
    var homeMusicSelected by remember { mutableStateOf(HomeMusicSettings.uri(context) != null) }
    var enableMusicAfterPick by rememberSaveable { mutableStateOf(false) }
    val musicPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri != null) {
            if(HomeMusicSettings.select(context, uri)) {
                homeMusicSelected = true
                if(enableMusicAfterPick) HomeMusicSettings.setEnabled(context, true)
                homeMusicEnabled = HomeMusicSettings.enabled(context)
            } else Toast.makeText(context, R.string.first_sin_music_select_failed, Toast.LENGTH_LONG).show()
        }
        enableMusicAfterPick = false
    }

    var inputRate by remember { mutableStateOf(prefs.controllerProcessingHz) }
    var showInputRate by remember { mutableStateOf(false) }
    var showMeasuredInputRate by remember { mutableStateOf(false) }
    if(showMeasuredInputRate) com.hdrdualcontroller.app.ui.main.InputRateTestDialog("Bluetooth (confirm controller is wireless)") { showMeasuredInputRate = false }
    var swapCrossMoon by remember { mutableStateOf(prefs.swapCrossMoon) }
	var rumble by remember { mutableStateOf(prefs.rumbleEnabled) }
	var motion by remember { mutableStateOf(prefs.motionEnabled) }
	var buttonHaptic by remember { mutableStateOf(prefs.buttonHapticEnabled) }
	var logVerbose by remember { mutableStateOf(prefs.logVerbose) }
	var dualsenseFeatures by remember { mutableStateOf(prefs.dualsenseFeatures) }
	var hdHaptics by remember { mutableStateOf(prefs.hdHaptics) }
	var dsFallback by remember { mutableStateOf(prefs.dualsenseFallback) } // NIXANI
	var fastConnect by remember { mutableStateOf(prefs.fastConnect) } // NIXANI
	var lowLatency by remember { mutableStateOf(prefs.lowLatency) } // NIXANI
	var keyframeOnLoss by remember { mutableStateOf(prefs.keyframeOnLoss) } // NIXANI v37
	var keepBackground by remember { mutableStateOf(prefs.keepBackground) } // NIXANI v34
	var pipMode by remember { mutableStateOf(prefs.pictureInPicture) }
	var dimPhone by remember { mutableStateOf(prefs.dimPhoneScreen) }
	var statusPerf by remember { mutableStateOf(prefs.statusPerformanceEnabled) } // NIXANI v36
	var overlayMode by remember { mutableStateOf(StreamOverlayMode.from(prefs.statusOverlayEnabled, prefs.statusOverlayMini)) }
	var xrGlasses by remember { mutableStateOf(prefs.xrGlassesMode) }
	var xrScale by remember { mutableStateOf(prefs.xrScreenScalePercent) }
    var xrAuto by remember { mutableStateOf(prefs.xrAutoDetect) }
    var xrRefresh by remember { mutableStateOf(prefs.xrRefreshPreference) }
	var xrPocket by remember { mutableStateOf(prefs.xrPocketBlackout) }
	var autoRotate by remember { mutableStateOf(prefs.autoScreenRotation) }
	var gameplayVolume by remember { mutableStateOf(prefs.gameplayVolumePercent) }
	var autoPause by remember { mutableStateOf(prefs.autoPause) } // NIXANI v37
	var pauseOptions by remember { mutableStateOf(prefs.pauseWithOptions) }
	val phonePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
	var dsBoost by remember { mutableStateOf(prefs.dualsenseHapticsBoostPercent) }
	var showDsBoost by remember { mutableStateOf(false) }
	var trigStrength by remember { mutableStateOf(prefs.triggerStrengthPercent) }
	var showTrigStrength by remember { mutableStateOf(false) }
	var trigFollow by remember { mutableStateOf(prefs.triggerFollowPs5) }
	var dsIntensity by remember { mutableStateOf(prefs.dualsenseIntensity) }
	var showDsIntensity by remember { mutableStateOf(false) }
	var hdSingle by remember { mutableStateOf(prefs.hdHapticsSingleBlock) }
	var micGain by remember { mutableStateOf(prefs.micGainPercent) }
	var showMicGain by remember { mutableStateOf(false) }
	var hdGain by remember { mutableStateOf(prefs.hdHapticsGainPercent) }
	var showHdGain by remember { mutableStateOf(false) }
	var hdBuffer by remember { mutableStateOf(prefs.hdHapticsBuffer) }
	var showHdBuffer by remember { mutableStateOf(false) }
	var resolution by remember { mutableStateOf(prefs.resolution) }
	var fps by remember { mutableStateOf(prefs.fps) }
	var codec by remember { mutableStateOf(prefs.codec) }
    var forceHdr by remember { mutableStateOf(prefs.forceHdr) }
	var bitrate by remember { mutableStateOf(prefs.bitrate) }
	var qualityPriority by remember { mutableStateOf(prefs.bitrateQualityPriority) }
	var showPerformancePreset by remember { mutableStateOf(false) }
	val performancePreset = when {
		lowLatency && qualityPriority -> R.string.performance_preset_custom
		lowLatency -> R.string.performance_preset_latency
		qualityPriority -> R.string.performance_preset_quality
		else -> R.string.performance_preset_balanced
	}
	var lastAutoRequest by remember { mutableStateOf(prefs.bitrateAutoLast) }
	var showResetBandwidth by remember { mutableStateOf(false) }
	var bitrateAuto by remember { mutableStateOf(0) }
	var homeUpload by remember { mutableStateOf(prefs.homeUploadText) } // NIXANI v39
	var showHomeUpload by remember { mutableStateOf(false) }
	val registeredCount by viewModel.registeredHostsCount.observeAsState(0)

	// El login de PSN vive en otra pantalla: se relee el Account ID al volver.
	var psnAccountId by remember { mutableStateOf<String?>(null) }
	var psnOnlineId by remember { mutableStateOf<String?>(null) }
	LifecycleResumeEffect(Unit) {
		psnAccountId = psnStore.accountId
		psnOnlineId = psnStore.onlineId
		overlayMode = StreamOverlayMode.from(prefs.statusOverlayEnabled, prefs.statusOverlayMini)
		onPauseOrDispose { }
	}

	var showResolution by remember { mutableStateOf(false) }
	var showFps by remember { mutableStateOf(false) }
	var showCodec by remember { mutableStateOf(false) }
	var showBitrate by remember { mutableStateOf(false) }
	LaunchedEffect(showBitrate) {
		if(showBitrate) bitrateAuto = runCatching { prefs.bitrateAuto }.getOrDefault(0)
	}

	// Los efectos de gatillo por Bluetooth necesitan BLUETOOTH_CONNECT: se pide al activar la opción.
	val bluetoothPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
		if(granted)
		{
			dualsenseFeatures = true
			prefs.dualsenseFeatures = true
		}
		else
			Toast.makeText(context, R.string.preferences_dualsense_features_denied, Toast.LENGTH_LONG).show()
	}

	val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
		val activity = context.findActivity()
		if(uri != null && activity != null)
			importSettingsFromUri(activity, uri, scope)
	}

    var categoryName by rememberSaveable { mutableStateOf(initialCategory?.name) }
    val tv = rememberTelevision()
    val category = categoryName?.let { name -> SettingsCategory.values().firstOrNull { it.name == name } }
    val shownCategory = if(tv) (category ?: SettingsCategory.STREAMING) else category
    val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    fun navigateBack() {
        if(!tv && category != null && initialCategory == null) categoryName = null else onBack()
    }
    BackHandler(enabled = !tv && category != null && initialCategory == null) { navigateBack() }
    AppScaffold(title = stringResource(shownCategory?.title ?: R.string.title_settings), onBack = { navigateBack() }) { padding ->
        val categories = SettingsCategory.values().filter { it != SettingsCategory.ACCOUNT }
        val settingsBody: @Composable () -> Unit = {
		Column(Modifier.padding(if(tv) androidx.compose.foundation.layout.PaddingValues(0.dp) else padding).verticalScroll(androidx.compose.runtime.key(shownCategory?.name) { rememberScrollState() }))
		{
            if(!tv && category == null) {
                val columns = if(LocalConfiguration.current.screenWidthDp >= 680) 3 else 2
                val tiles: List<Pair<SettingsCategory?, Int>> = listOf(null to R.string.preferences_logs_title) + categories.map { it to it.title }
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    tiles.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { (item, title) ->
                                SettingsShortcutTile(item?.icon ?: R.drawable.ic_log, title,
                                    onClick = { if(item == null) onOpenLogs() else categoryName = item.name },
                                    modifier = Modifier.weight(1f))
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            if(shownCategory == SettingsCategory.APPEARANCE) AppearanceSettingsPane()
            if(shownCategory == SettingsCategory.CONSOLE) ConsoleAppearanceSettingsPane()
            if(shownCategory == SettingsCategory.SYNC) UniversalSyncSettingsPane()
            if(shownCategory == SettingsCategory.CONNECTION) ConnectionSettingsPane(emptyList(), ps5 = true)
            if(shownCategory == SettingsCategory.VIDEO) {
                val fsr = remember { context.getSharedPreferences("fsr1", 0) }
                var enabled by remember { mutableStateOf(fsr.getBoolean("enabled", false)) }
                var sharp by remember { mutableStateOf(fsr.getInt("sharp", 40)) }
                var outputMode by remember { mutableStateOf(com.hdrdualcontroller.app.session.UpscaleOutputMode.fromValue(fsr.getString("outputMode", null))) }
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("AMD FSR 1.0 (experimental)", Modifier.weight(1f))
                }
                Text("AMD FidelityFX Super Resolution 1.0, MIT license. Copyright (c) 2021 Advanced Micro Devices, Inc. Off keeps the decoder on the direct surface.",
                    Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Enable FSR", Modifier.weight(1f))
                    androidx.compose.material3.Switch(checked = enabled, onCheckedChange = {
                        enabled = it
                        fsr.edit().putBoolean("enabled", it).apply()
                    }, modifier = Modifier.dpadTarget(androidx.compose.foundation.shape.CircleShape))
                }
                if (enabled) {
                    Text("Upscaled output · next SDR session", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).horizontalRowFocus(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    com.hdrdualcontroller.app.session.UpscaleOutputMode.entries.forEach { mode ->
                        FilterChip(selected = outputMode == mode, onClick = {
                            outputMode = mode
                            fsr.edit().putString("outputMode", mode.value).apply()
                        }, label = { Text(when(mode) {
                            com.hdrdualcontroller.app.session.UpscaleOutputMode.DISPLAY -> "Display Max"
                            com.hdrdualcontroller.app.session.UpscaleOutputMode.QHD -> "2K"
                            com.hdrdualcontroller.app.session.UpscaleOutputMode.UHD -> "4K"
                        }) }, modifier = Modifier.weight(1f).dpadTarget())
                    } }
                    Text("Client-side rendering only. The console stream stays at its selected resolution. Requires a compatible active display; HDR, unsupported sizes, or slow rendering use the existing safe output path.",
                        Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                    Text("Sharpening $sharp% · Next SDR session · Requires at least stream resolution",
                        Modifier.padding(horizontal = 16.dp))
                    androidx.compose.material3.Slider(value = sharp.toFloat(), onValueChange = {
                        sharp = it.toInt()
                    }, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).dpadTarget(),
                        valueRange = 0f..100f, steps = 19,
                        onValueChangeFinished = { fsr.edit().putInt("sharp", sharp).apply() })
                }
			ClickItem(R.drawable.ic_fps, R.string.performance_preset_title, stringResource(performancePreset)) {
				showPerformancePreset = true
			}
			ClickItem(R.drawable.ic_resolution, R.string.preferences_resolution_title, stringResource(resolution.title) + " · Restarts on the next stream") { showResolution = true }
			ClickItem(R.drawable.ic_fps, R.string.preferences_fps_title, stringResource(fps.title) + " · Restarts on the next stream") { showFps = true }
			ClickItem(R.drawable.ic_codec, R.string.preferences_codec_title, stringResource(codec.title) + " · Restarts on the next stream") { showCodec = true }
			SwitchItem(R.drawable.ic_resolution, R.string.preferences_xr_glasses_title, R.string.preferences_xr_glasses_summary, xrGlasses) {
				xrGlasses = it
				prefs.xrGlassesMode = it
				if(it && prefs.xrScreenScalePercent == 100)
				{
					xrScale = 96
					prefs.xrScreenScalePercent = 96
				}
			}
            var xrAutoExternal by remember { mutableStateOf(prefs.xrAutoExternal) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-enable XR on an external display")
                    Text("USB-C DisplayPort or a Presentation display. A normal TV still needs the manual XR switch.", style = MaterialTheme.typography.bodySmall)
                }
                androidx.compose.material3.Switch(checked = xrAutoExternal, onCheckedChange = { xrAutoExternal = it; prefs.xrAutoExternal = it }, modifier = Modifier.dpadTarget())
            }
            val xrDevice = remember { com.hdrdualcontroller.app.stream.XrDeviceProfile(context, android.os.Build.MODEL) }
            var xrSize by remember { mutableStateOf(xrDevice.sizePercent) }
            var xrOffsetX by remember { mutableStateOf(xrDevice.offsetX) }
            var xrOffsetY by remember { mutableStateOf(xrDevice.offsetY) }
            var xrSafe by remember { mutableStateOf(xrDevice.safeMarginDp) }
            var xrWide by remember { mutableStateOf(xrDevice.ultrawideLetterbox) }
            Text("Virtual screen size $xrSize%", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            androidx.compose.material3.Slider(value = xrSize.toFloat(), onValueChange = { xrSize = it.toInt(); xrDevice.sizePercent = xrSize }, valueRange = 50f..100f, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).dpadTarget())
            Text("Position X $xrOffsetX / Y $xrOffsetY", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            androidx.compose.material3.Slider(value = xrOffsetX.toFloat(), onValueChange = { xrOffsetX = it.toInt(); xrDevice.offsetX = xrOffsetX }, valueRange = -20f..20f, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).dpadTarget())
            androidx.compose.material3.Slider(value = xrOffsetY.toFloat(), onValueChange = { xrOffsetY = it.toInt(); xrDevice.offsetY = xrOffsetY }, valueRange = -20f..20f, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).dpadTarget())
            Text("Safe-area margin $xrSafe dp", Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            androidx.compose.material3.Slider(value = xrSafe.toFloat(), onValueChange = { xrSafe = it.toInt(); xrDevice.safeMarginDp = xrSafe }, valueRange = 0f..64f, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).dpadTarget())
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Ultrawide letterbox", Modifier.weight(1f))
                androidx.compose.material3.Switch(checked = xrWide, onCheckedChange = { xrWide = it; xrDevice.ultrawideLetterbox = it }, modifier = Modifier.dpadTarget())
            }
            Text("Head tracking / 3DoF is not available without a glasses vendor SDK. First Sin does not fake head tracking.",
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Detect named XR displays")
                    Text("If Pocket TV reports a generic display, enable XR Glasses Mode manually.", style = MaterialTheme.typography.bodySmall)
                }
                androidx.compose.material3.Switch(checked = xrAuto, onCheckedChange = { xrAuto = it; prefs.xrAutoDetect = it }, modifier = Modifier.dpadTarget())
            }
            if(xrGlasses || xrAuto) {
                Text("XR output refresh preference", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 60, 120).forEach { rate ->
                        FilterChip(selected = xrRefresh == rate, onClick = { xrRefresh = rate; prefs.xrRefreshPreference = rate },
                            label = { Text(if(rate == 0) "Auto" else "$rate Hz", maxLines = 1, softWrap = false) }, modifier = Modifier.dpadTarget())
                    }
                }
                Text("Auto keeps a compatible current Pocket TV output. 60/120 Hz is only requested if Android reports a compatible mode; stream stays at its selected FPS.",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))

				Text(
					stringResource(R.string.preferences_xr_scale_title) + " · " + stringResource(R.string.preferences_xr_scale_summary, xrScale),
					Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
				androidx.compose.material3.Slider(
					value = xrScale.toFloat(),
					onValueChange = {
						xrScale = it.toInt().coerceIn(90, 100)
						prefs.xrScreenScalePercent = xrScale
					},
					valueRange = 90f..100f,
					steps = 9,
					modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).dpadTarget())
			}
			val phoneXr = !context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK) &&
				(LocalConfiguration.current.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK) != android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
			if(phoneXr) {
				SwitchItem(R.drawable.ic_resolution, R.string.preferences_xr_pocket_title, R.string.preferences_xr_pocket_summary, xrPocket) {
					xrPocket = it
					prefs.xrPocketBlackout = it
				}
			}

            }
            if(shownCategory == SettingsCategory.CONTROLLER) {
                TextButton(onClick = { showMeasuredInputRate = true }, modifier = Modifier.padding(horizontal = 8.dp).dpadTarget()) {
                    Text("Input rate test · 10 s")
                }
                Text("Android-delivered samples, not controller hardware polling.", modifier = Modifier.padding(horizontal = 16.dp))
                Text("Controller input processing", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                TextButton(onClick = { showInputRate = true }, modifier = Modifier.padding(horizontal = 8.dp).dpadTarget()) {
                    Text(if(inputRate == 0) "Automatic" else "$inputRate Hz" + if(inputRate == 1000) " (experimental)" else "")
                }
                Text("Analog processing ceiling, not hardware polling. Unbuffered delivery follows the input rate test A/B setting when stable. Thermal and recovery safeguards apply. Button transitions remain immediate.", modifier = Modifier.padding(horizontal = 16.dp))
                var localInterval by remember { mutableStateOf(prefs.localFeedbackIntervalMs) }
                Text("Local controller feedback A/B test", modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1, 4).forEach { ms ->
                        androidx.compose.material3.FilterChip(selected = localInterval == ms,
                            onClick = { localInterval = ms; prefs.localFeedbackIntervalMs = ms },
                            label = { Text("$ms ms") }, modifier = Modifier.dpadTarget())
                    }
                }
                Text("Applies on the next eligible Local session. Away retains 4 ms. This is packet pacing, not controller polling.", modifier = Modifier.padding(horizontal = 16.dp))
                var inputFirst by remember { mutableStateOf(prefs.controllerInputFirst) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Controller input first on Wi-Fi")
                        Text("Default on. On Wi-Fi, marks controller and control packets DSCP EF so WMM can prefer them. No effect on Ethernet. Video packets stay unmarked. A latency gain is not claimed unless measured.", style = MaterialTheme.typography.bodySmall)
                    }
                    androidx.compose.material3.Switch(checked = inputFirst, onCheckedChange = { inputFirst = it; prefs.controllerInputFirst = it }, modifier = Modifier.dpadTarget())
                }
                if(showInputRate) AlertDialog(onDismissRequest = { showInputRate = false }, title = { Text("Input processing rate") }, text = {
                    Column { listOf(0, 125, 250, 500, 1000).forEach { hz ->
                        Row(Modifier.fillMaxWidth().selectable(selected = inputRate == hz, onClick = { inputRate = hz; prefs.controllerProcessingHz = hz; showInputRate = false }).dpadTarget().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = inputRate == hz, onClick = null)
                            Text(if(hz == 0) "Automatic (recommended)" else "$hz Hz" + if(hz == 1000) " (experimental)" else "", Modifier.padding(start = 16.dp))
                        }
                    } }
                }, confirmButton = { TextButton(onClick = { showInputRate = false }, modifier = Modifier.dpadTarget()) { Text("Close") } })
			ClickItem(R.drawable.ic_gamepad, R.string.preferences_button_remap_title, stringResource(R.string.preferences_button_remap_summary), onOpenButtonMapping)
			val edgeProfiles = remember { com.hdrdualcontroller.app.dualsense.EdgeProfileStore(context) }
			var edgeSlot by remember { mutableStateOf(edgeProfiles.activeSlot()) }
			Text("Edge mapping profile $edgeSlot", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            val profileFocus = remember { List(6) { FocusRequester() } }
            listOf(1, 2, 3).forEach { slot ->
                fun target(index: Int): Modifier = Modifier.focusRequester(profileFocus[index]).focusProperties {
                    left = profileFocus.getOrNull(index - 1) ?: FocusRequester.Cancel
                    right = profileFocus.getOrNull(index + 1) ?: FocusRequester.Cancel
                }
                Row(Modifier.padding(horizontal = 16.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.FilterChip(selected = edgeSlot == slot, onClick = { edgeSlot = slot; edgeProfiles.setSlot(slot) },
                        label = { Text("Profile $slot") }, modifier = target((slot - 1) * 2).dpadTarget())
                    TextButton(onClick = { edgeProfiles.resetMapping(slot) }, modifier = target((slot - 1) * 2 + 1).dpadTarget()) { Text("Reset profile $slot") }
                }
            }
			Text(edgeProfiles.hardwareProfileLabel(null), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
			Text("Fn shortcuts work only while Fn is held. Without Fn, Options, Share, and the D-pad still go to the game.",
				style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
			listOf("fn_options" to "Fn + Options", "fn_share" to "Fn + Share", "fn_dpad_up" to "Fn + D-pad Up", "fn_dpad_down" to "Fn + D-pad Down").forEach { (key, label) ->
				var action by remember { mutableStateOf(com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.load(context)[key] ?: com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action.NONE) }
				TextButton(onClick = {
					val values = com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action.values()
					action = values[(values.indexOf(action) + 1) % values.size]
					com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.save(context, key, action)
				}, modifier = Modifier.padding(horizontal = 8.dp).dpadTarget()) { Text("$label: ${action.name}") }
			}
			SwitchItem(R.drawable.ic_gamepad, R.string.preferences_swap_cross_moon_title, R.string.preferences_swap_cross_moon_summary, swapCrossMoon) {
				swapCrossMoon = it; prefs.swapCrossMoon = it
			}
			SwitchItem(R.drawable.ic_gamepad, R.string.preferences_dualsense_features_title, R.string.preferences_dualsense_features_summary, dualsenseFeatures) { enabled ->
				if(!enabled)
				{
					dualsenseFeatures = false
					prefs.dualsenseFeatures = false
				}
				else if(ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED)
				{
					dualsenseFeatures = true
					prefs.dualsenseFeatures = true
				}
				else
					bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
			}
			Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				DrawableIcon(R.drawable.ic_gamepad, null)
				Text("Adaptive triggers", style = MaterialTheme.typography.titleSmall)
			}
			SwitchItem(R.drawable.ic_gamepad, R.string.preferences_trigger_follow_ps5_title, R.string.preferences_trigger_follow_ps5_summary, trigFollow) {
				trigFollow = it; prefs.triggerFollowPs5 = it
			}
			ClickItem(R.drawable.ic_gamepad, R.string.preferences_trigger_strength_title, stringResource(R.string.preferences_trigger_strength_value, trigStrength)) { showTrigStrength = true }
			ClickItem(R.drawable.ic_gamepad, R.string.trigger_test_title, stringResource(R.string.trigger_test_summary)) {
				// v30: TriggerTest does all Bluetooth/USB work on a background thread and reports back on the main thread.
				if(trigStrength <= 0)
					Toast.makeText(context, R.string.trigger_test_off, Toast.LENGTH_LONG).show()
				else
					TriggerTest.run(context, trigStrength) { result ->
						val message = when(result)
						{
							TriggerTest.Result.NO_CONTROLLER -> R.string.trigger_test_none
							TriggerTest.Result.USB_NO_PERMISSION -> R.string.trigger_test_usb_permission
							TriggerTest.Result.USB_REFUSED -> R.string.trigger_test_usb_refused
							TriggerTest.Result.FAILED -> R.string.trigger_test_failed
							else -> R.string.trigger_test_running
						}
						Toast.makeText(context, message, Toast.LENGTH_LONG).show()
					}
			}
			SwitchItem(R.drawable.ic_gamepad, R.string.preferences_dualsense_fallback_title, R.string.preferences_dualsense_fallback_summary, dsFallback) {
				dsFallback = it; prefs.dualsenseFallback = it
			}
			SwitchItem(R.drawable.ic_motion, R.string.preferences_motion_enabled_title, R.string.preferences_motion_enabled_summary, motion) {
				motion = it; prefs.motionEnabled = it
			}
			Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				DrawableIcon(R.drawable.ic_rumble, null)
				Text("Vibration, haptics and rumble", style = MaterialTheme.typography.titleSmall)
			}
			SwitchItem(R.drawable.ic_rumble, R.string.preferences_hd_haptics_title, R.string.preferences_hd_haptics_summary, hdHaptics) {
				hdHaptics = it; prefs.hdHaptics = it
			}
			ClickItem(R.drawable.ic_rumble, R.string.preferences_dualsense_intensity_title, stringResource(intensityLabel(dsIntensity))) { showDsIntensity = true }
			ClickItem(R.drawable.ic_rumble, R.string.preferences_dualsense_haptics_boost_title, stringResource(R.string.preferences_dualsense_haptics_boost_value, dsBoost)) { showDsBoost = true }
			ClickItem(R.drawable.ic_rumble, R.string.haptics_test_title, stringResource(R.string.haptics_test_summary)) {
				VibrationTest.run(context) { ok ->
					if(!ok)
						Toast.makeText(context, R.string.haptics_test_none, Toast.LENGTH_SHORT).show()
				}
			}
			SwitchItem(R.drawable.ic_rumble, R.string.preferences_rumble_enabled_title, R.string.preferences_rumble_enabled_summary, rumble) {
				rumble = it; prefs.rumbleEnabled = it
			}
			SwitchItem(R.drawable.ic_button_haptic, R.string.preferences_button_haptic_enabled_title, R.string.preferences_button_haptic_enabled_summary, buttonHaptic) {
				buttonHaptic = it; prefs.buttonHapticEnabled = it
			}

            }
            if(shownCategory == SettingsCategory.AUDIO) {
                var audioBufferMs by remember { mutableStateOf(context.getSharedPreferences("first_sin_audio", android.content.Context.MODE_PRIVATE).getInt("buffer_ms", 20)) }
                var swapStereo by remember { mutableStateOf(context.getSharedPreferences("first_sin_audio", android.content.Context.MODE_PRIVATE).getBoolean("swap_stereo", false)) }
                Text(if(audioBufferMs <= 20) "Audio output buffer · Device minimum" else "Audio output buffer · $audioBufferMs ms requested", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    listOf(20 to "Minimum delay", 40 to "Balanced", 60 to "Stability").forEach { (ms, label) ->
                        FilterChip(selected = if(ms == 20) audioBufferMs <= 20 else audioBufferMs == ms, onClick = {
                            audioBufferMs = ms
                            context.getSharedPreferences("first_sin_audio", 0).edit().putInt("buffer_ms", ms).apply()
                        }, label = { Text(label) }, modifier = Modifier.dpadTarget())
                    }
                    Text("Applies next stream. The audio driver may limit the requested buffer.", style = MaterialTheme.typography.bodySmall)
                }
                androidx.compose.material3.Slider(
                    value = audioBufferMs.toFloat(),
                    onValueChange = {
                        audioBufferMs = it.toInt().coerceIn(10, 80)
                        context.getSharedPreferences("first_sin_audio", android.content.Context.MODE_PRIVATE).edit().putInt("buffer_ms", audioBufferMs).apply()
                    },
                    valueRange = 10f..80f,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).dpadTarget()
                )
                SwitchItem(R.drawable.ic_headphones, R.string.first_sin_audio_swap_title, R.string.first_sin_audio_swap_summary, swapStereo) {
                    swapStereo = it
                    context.getSharedPreferences("first_sin_audio", android.content.Context.MODE_PRIVATE).edit().putBoolean("swap_stereo", it).apply()
                }
                SwitchItem(R.drawable.ic_headphones, R.string.first_sin_music_title, R.string.first_sin_music_summary, homeMusicEnabled) { enabled ->
                    if(enabled && !homeMusicSelected) {
                        enableMusicAfterPick = true
                        musicPicker.launch(arrayOf("audio/*"))
                    } else {
                        HomeMusicSettings.setEnabled(context, enabled)
                        homeMusicEnabled = HomeMusicSettings.enabled(context)
                    }
                }
                ClickItem(R.drawable.ic_headphones, R.string.first_sin_music_select,
                    stringResource(if(homeMusicSelected) R.string.first_sin_music_selected else R.string.first_sin_music_none)) {
                    enableMusicAfterPick = false
                    musicPicker.launch(arrayOf("audio/*"))
                }
                if(homeMusicSelected) {
                    TextButton(onClick = {
                        HomeMusicSettings.clear(context)
                        homeMusicSelected = false
                        homeMusicEnabled = false
                    }, modifier = Modifier.padding(horizontal = 16.dp).dpadTarget()) { Text(stringResource(R.string.first_sin_music_clear)) }
                }
			ClickItem(R.drawable.ic_gamepad, R.string.preferences_mic_gain_title, stringResource(R.string.preferences_mic_gain_value, micGain)) { showMicGain = true }
                Text(stringResource(R.string.first_sin_gameplay_volume) + " $gameplayVolume%", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                androidx.compose.material3.Slider(
                    value = gameplayVolume.toFloat(),
                    onValueChange = {
                        gameplayVolume = it.toInt()
                        prefs.gameplayVolumePercent = gameplayVolume
                        com.hdrdualcontroller.app.lib.PsnHolepunch.setAudioVolume(gameplayVolume)
                    },
                    valueRange = 0f..100f,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).dpadTarget()
                )

            }
            if(shownCategory == SettingsCategory.STREAMING) {
			SwitchItem(R.drawable.ic_discover_on, R.string.preferences_fast_connect_title, R.string.preferences_fast_connect_summary, fastConnect) {
				fastConnect = it; prefs.fastConnect = it
			}
			SwitchItem(R.drawable.ic_discover_on, R.string.preferences_keyframe_loss_title, R.string.preferences_keyframe_loss_summary, keyframeOnLoss) {
				keyframeOnLoss = it; prefs.keyframeOnLoss = it
			}
			SwitchItem(R.drawable.ic_discover_on, R.string.preferences_low_latency_title, R.string.preferences_low_latency_summary, lowLatency) {
				lowLatency = it; prefs.lowLatency = it
			}
			Text("Decoder low latency applies when the next stream starts.", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
			if (lowLatency) {
                val timing = remember { context.getSharedPreferences("streamTools", 0) }
                var chosen by remember { mutableStateOf(com.hdrdualcontroller.app.stream.LatencyProfile.fromId(timing.getInt("pacing", 0)).id) }
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Text("Frame pacing · Next session", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth().horizontalRowFocus(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    com.hdrdualcontroller.app.stream.LatencyProfile.entries.forEach { profile ->
                        FilterChip(selected = chosen == profile.id, onClick = {
                            chosen = profile.id
                            timing.edit().putInt("pacing", profile.id).apply()
                        }, label = { Text(profile.title) }, modifier = Modifier.weight(1f).dpadTarget())
                    } }
                    Text(com.hdrdualcontroller.app.stream.LatencyProfile.fromId(chosen).detail)
                }
            }
            SwitchItem(R.drawable.ic_discover_on, R.string.preferences_keep_background_title, R.string.preferences_keep_background_summary, keepBackground) {
				keepBackground = it; prefs.keepBackground = it
			}
			SwitchItem(R.drawable.ic_discover_on, R.string.preferences_pip_title, R.string.preferences_pip_summary, pipMode) {
				pipMode = it; prefs.pictureInPicture = it
			}
			SwitchItem(R.drawable.ic_discover_on, R.string.preferences_dim_phone_title, R.string.preferences_dim_phone_summary, dimPhone) {
				dimPhone = it; prefs.dimPhoneScreen = it
			}
			SwitchItem(R.drawable.ic_discover_on, R.string.preferences_auto_pause_title, R.string.preferences_auto_pause_summary, autoPause) {
				autoPause = it; prefs.autoPause = it
				if(it && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
					phonePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
			}
			SwitchItem(R.drawable.ic_discover_on, R.string.preferences_pause_options_title, R.string.preferences_pause_options_summary, pauseOptions) {
				pauseOptions = it; prefs.pauseWithOptions = it
			}
			PerformanceOverlaySelector(overlayMode) { mode ->
				overlayMode = mode
				val (overlayOn, mini) = mode.storedFlags()
				prefs.statusOverlayEnabled = overlayOn
				prefs.statusOverlayMini = mini
			}
            var overlayStyle by remember { mutableStateOf(prefs.statusOverlayCategorized) }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).horizontalRowFocus(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !overlayStyle, onClick = { overlayStyle = false; prefs.statusOverlayCategorized = false }, label = { Text(stringResource(R.string.stream_mini_top_bar)) }, modifier = Modifier.dpadTarget())
                FilterChip(selected = overlayStyle, onClick = { overlayStyle = true; prefs.statusOverlayCategorized = true }, label = { Text(stringResource(R.string.stream_mini_categorized)) }, modifier = Modifier.dpadTarget())
            }
            StreamToolOrderSettings()
			SwitchItem(R.drawable.ic_discover_on, R.string.preferences_status_perf_title, R.string.preferences_status_perf_summary, statusPerf) {
				statusPerf = it; prefs.statusPerformanceEnabled = it
			}
			SwitchItem(R.drawable.ic_discover_on, R.string.first_sin_auto_rotate_title, R.string.first_sin_auto_rotate_summary, autoRotate) {
				autoRotate = it; prefs.autoScreenRotation = it
				context.findActivity()?.let { activity ->
					if(!activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK))
						activity.requestedOrientation = if(it) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
							else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
				}
			}
			val breakPrefs = remember { context.getSharedPreferences("streamTools", 0) }
			var breakReminder by remember { mutableStateOf(breakPrefs.getBoolean(BreakReminderPolicy.PREF_ENABLED, false)) }
			SwitchItem(R.drawable.ic_discover_on, R.string.preferences_break_reminder_title, R.string.preferences_break_reminder_summary, breakReminder) {
				breakReminder = it
				breakPrefs.edit().putBoolean(BreakReminderPolicy.PREF_ENABLED, it)
					.putInt(BreakReminderPolicy.PREF_INTERVAL, BreakReminderPolicy.DEFAULT_INTERVAL_MINUTES).apply()
			}

            }
            if(shownCategory == SettingsCategory.CONSOLE || shownCategory == SettingsCategory.ACCOUNT) {
			if(psnAccountId == null)
				ClickItem(
					R.drawable.ic_psn_id, R.string.psn_sign_in,
					stringResource(R.string.psn_account_signed_out), onPsnLogin)
			else
			{
				ClickItem(
					R.drawable.ic_psn_id, R.string.psn_account_title,
					psnOnlineId?.let { stringResource(R.string.psn_account_signed_in, it) }
						?: stringResource(R.string.psn_account_signed_in_unknown_name),
					onPsnLogin)
				ClickItem(
					R.drawable.ic_close, R.string.psn_sign_out,
					stringResource(R.string.psn_sign_out_summary)
				) {
					psnStore.clear()
					psnAccountId = null
					psnOnlineId = null
				}
			}
			ClickItem(
				R.drawable.ic_gamepad, R.string.preferences_registered_hosts_title,
				stringResource(R.string.preferences_registered_hosts_summary, registeredCount), onOpenRegisteredHosts)

            }
            if(shownCategory == SettingsCategory.DEVELOPER) {
			ExpertBitrateSettings()
			ClickItem(R.drawable.ic_rumble, R.string.preferences_hd_haptics_gain_title, stringResource(R.string.preferences_hd_haptics_gain_value, hdGain)) { showHdGain = true }
			ClickItem(R.drawable.ic_rumble, R.string.preferences_hd_haptics_buffer_title, stringResource(R.string.preferences_hd_haptics_buffer_value, hdBuffer)) { showHdBuffer = true }
			SwitchItem(R.drawable.ic_rumble, R.string.preferences_hd_haptics_single_title, R.string.preferences_hd_haptics_single_summary, hdSingle) {
				hdSingle = it; prefs.hdHapticsSingleBlock = it
			}
            ClickItem(R.drawable.ic_rumble, R.string.hd_haptics_pattern_title, stringResource(R.string.hd_haptics_pattern_summary)) {
                val actual = Preferences(context)
                com.hdrdualcontroller.app.dualsense.HdHapticsPattern.run(context, actual.hdHapticsSingleBlock, actual.hdHapticsBuffer) { ok ->
                    Toast.makeText(context, if(ok) "HD click train submitted" else "HD test incomplete: check Bluetooth and retry", Toast.LENGTH_LONG).show()
                }
            }
			// En release el nivel VERBOSE nativo nunca se activa (NDEBUG), así que el ajuste solo tiene sentido en depuración.
			if(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0)
				SwitchItem(R.drawable.ic_log, R.string.preferences_log_verbose_title, R.string.preferences_log_verbose_summary, logVerbose) {
					logVerbose = it; prefs.logVerbose = it
				}
			var beta49Recovery by remember { mutableStateOf(prefs.beta49Recovery) }
			SwitchItem(R.drawable.ic_log, R.string.developer_beta49_recovery_title, R.string.developer_beta49_recovery_summary, beta49Recovery) {
				beta49Recovery = it
				prefs.beta49Recovery = it
				runCatching { com.hdrdualcontroller.app.lib.PsnHolepunch.setBeta49Recovery(it) }
			}
			Text("Beta 49 recovery paths. Off uses the previous key window, reorder wait, and IDR skip. Leave off unless testing.", style = MaterialTheme.typography.bodySmall)
			var showStickTest by remember { mutableStateOf(false) }
			var networkTest by remember { mutableStateOf("Reads the latest session log for Senkusha ping and MTU.") }
			if(showStickTest) ControllerCircleTestDialog { showStickTest = false }
			ClickItem(R.drawable.ic_gamepad, R.string.developer_dualsense_spike_title, "30-second stick circle test") {
				showStickTest = true
			}
			ClickItem(R.drawable.ic_discover_on, R.string.preferences_export_settings_title, networkTest) {
				scope.launch {
                    val line = withContext(Dispatchers.IO) {
                        val log = com.hdrdualcontroller.app.common.LogManager(context).files.firstOrNull { !it.isSynced }?.file
                        log?.takeIf { it.isFile }?.useLines { lines ->
                            lines.lastOrNull { it.contains("measured MTU") || it.contains("Senkusha determined") }
                        }
                    }
                    networkTest = line ?: "Network test: no Senkusha measurement in the latest session log yet."
                }
			}
			ClickItem(R.drawable.ic_export, R.string.preferences_export_settings_title, stringResource(R.string.preferences_export_settings_summary)) {
				context.findActivity()?.let { exportAndShareAllSettings(it, scope) }
			}
			ClickItem(R.drawable.ic_import, R.string.preferences_import_settings_title, stringResource(R.string.preferences_import_settings_summary)) {
				importLauncher.launch(arrayOf("application/json"))
			}

            }
            // Debug-only diagnostics remain available on their own tile.
            if(shownCategory == SettingsCategory.DEVELOPER && debug) {
				ClickItem(R.drawable.ic_gamepad, R.string.developer_dualsense_spike_title, stringResource(R.string.developer_dualsense_spike_summary), onOpenDualSenseSpike)
				ClickItem(R.drawable.ic_gamepad, R.string.developer_bluetooth_spike_title, stringResource(R.string.developer_bluetooth_spike_summary), onOpenBluetoothSpike)
				ClickItem(R.drawable.ic_motion, R.string.developer_motion_spike_title, stringResource(R.string.developer_motion_spike_summary), onOpenMotionSpike)
			}
		}
        }
        if(tv) {
            val railFocus = remember { FocusRequester() }
            Row(Modifier.padding(padding).fillMaxSize()) {
                Column(Modifier.width((LocalConfiguration.current.screenWidthDp * 0.26f).coerceIn(132f, 240f).dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Settings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(8.dp))
                    FilterChip(selected = false, onClick = onOpenLogs, label = { Text(stringResource(R.string.preferences_logs_title)) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).tvConfirm(onClick = onOpenLogs).dpadTarget())
                    categories.forEach { item ->
                        FilterChip(
                            selected = shownCategory == item,
                            onClick = { categoryName = item.name },
                            label = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    DrawableIcon(item.icon, null)
                                    Text(stringResource(item.title))
                                }
                            },
                            modifier = Modifier
                                .then(if(shownCategory == item) Modifier.focusRequester(railFocus) else Modifier)
                                .fillMaxWidth().heightIn(min = 52.dp).tvConfirm { categoryName = item.name }.dpadTarget()
                        )
                    }
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight()
                        .focusProperties { exit = { direction ->
                            if(direction == FocusDirection.Left) railFocus else FocusRequester.Default
                        } }
                        .focusGroup()
                ) { settingsBody() }
            }
        } else settingsBody()
	}

	if(showResetBandwidth)
		AlertDialog(onDismissRequest = { showResetBandwidth = false },
			title = { Text(stringResource(R.string.first_sin_reset_bandwidth)) },
			text = { Text(stringResource(R.string.first_sin_reset_bandwidth_summary)) },
			confirmButton = { TextButton(modifier = Modifier.dpadTarget(), onClick = {
				com.hdrdualcontroller.app.stream.BitrateAuto.resetLearned(context)
				lastAutoRequest = prefs.bitrateAutoLast
				showResetBandwidth = false
			}) { Text(stringResource(R.string.first_sin_reset_confirm)) } },
			dismissButton = { TextButton(onClick = { showResetBandwidth = false }, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.action_cancel)) } })
	if(showPerformancePreset)
		ChoiceDialog(
			R.string.performance_preset_title,
			listOf(R.string.performance_preset_latency, R.string.performance_preset_balanced, R.string.performance_preset_quality),
			performancePreset, { stringResource(it) }, { showPerformancePreset = false }) { selected ->
			// Change only these two explicit tuning switches. Preserve resolution, FPS,
			// codec, bitrate (including manual settings), home upload cap and controller preferences.
			lowLatency = selected == R.string.performance_preset_latency
			qualityPriority = selected == R.string.performance_preset_quality
			prefs.lowLatency = lowLatency
			prefs.bitrateQualityPriority = qualityPriority
		}
	if(showResolution)
		ChoiceDialog(
			R.string.preferences_resolution_title, Preferences.resolutionAll.toList(), resolution,
			{ stringResource(it.title) }, { showResolution = false }) { resolution = it; prefs.resolution = it }
	if(showFps)
		ChoiceDialog(
			R.string.preferences_fps_title, Preferences.fpsAll.toList(), fps,
			{ stringResource(it.title) }, { showFps = false }) { fps = it; prefs.fps = it }
	if(showCodec)
		ChoiceDialog(
			R.string.preferences_codec_title, Preferences.codecAll.toList(), codec,
			{ stringResource(it.title) }, { showCodec = false }) { codec = it; prefs.codec = it }
	if(showDsIntensity)
		ChoiceDialog(
			R.string.preferences_dualsense_intensity_title, listOf(1, 2, 0), dsIntensity,
			{ stringResource(intensityLabel(it)) }, { showDsIntensity = false }) { dsIntensity = it; prefs.dualsenseIntensity = it }
	if(showDsBoost)
		ChoiceDialog(
			R.string.preferences_dualsense_haptics_boost_title, listOf(0, 10, 20, 35, 50, 75, 100), dsBoost,
			{ stringResource(R.string.preferences_dualsense_haptics_boost_value, it) }, { showDsBoost = false }) { dsBoost = it; prefs.dualsenseHapticsBoostPercent = it }
	if(showTrigStrength)
		ChoiceDialog(
			R.string.preferences_trigger_strength_title, listOf(0, 25, 50, 75, 100, 125, 150, 200), trigStrength,
			{ stringResource(R.string.preferences_trigger_strength_value, it) }, { showTrigStrength = false }) { trigStrength = it; prefs.triggerStrengthPercent = it }
	if(showHdGain)
		ChoiceDialog(
			R.string.preferences_hd_haptics_gain_title, listOf(50, 100, 150, 200, 300, 400), hdGain,
			{ stringResource(R.string.preferences_hd_haptics_gain_value, it) }, { showHdGain = false }) { hdGain = it; prefs.hdHapticsGainPercent = it }
	if(showHdBuffer)
		ChoiceDialog(
			R.string.preferences_hd_haptics_buffer_title, listOf(16, 24, 32, 48, 64), hdBuffer,
			{ stringResource(R.string.preferences_hd_haptics_buffer_value, it) }, { showHdBuffer = false }) { hdBuffer = it; prefs.hdHapticsBuffer = it }
	if(showMicGain)
		ChoiceDialog(
			R.string.preferences_mic_gain_title, listOf(100, 200, 300, 400, 600, 800), micGain,
			{ stringResource(R.string.preferences_mic_gain_value, it) }, { showMicGain = false }) { micGain = it; prefs.micGainPercent = it }
	if(showBitrate)
		BitrateDialog(bitrate, bitrateAuto, { showBitrate = false }) {
			prefs.bitrate = it
			bitrate = prefs.bitrate
		}
	if(showHomeUpload)
		HomeUploadDialog(homeUpload, { showHomeUpload = false }) {
			prefs.homeUploadText = it
			homeUpload = prefs.homeUploadText
			showHomeUpload = false
		}
}

@Composable
private fun StreamToolOrderSettings()
{
	val context = LocalContext.current
	val prefs = remember { context.getSharedPreferences("streamTools", 0) }
	var order by remember {
		mutableStateOf(com.hdrdualcontroller.app.stream.StreamToolOrder.resolve(
			prefs.getString("order", null)?.split(",")?.filter { it.isNotBlank() }))
	}
	Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        var customize by remember { mutableStateOf(prefs.getBoolean("customizeOrder", false)) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Customize overlay button order", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Switch(checked = customize, onCheckedChange = { customize = it; prefs.edit().putBoolean("customizeOrder", it).apply() }, modifier = Modifier.dpadTarget())
        }
        if(customize) order.forEach { id ->
			Row(Modifier.fillMaxWidth().padding(top = 4.dp).horizontalRowFocus(), verticalAlignment = Alignment.CenterVertically) {
				Text(id.uppercase(), modifier = Modifier.weight(1f))
				TextButton(onClick = {
					order = com.hdrdualcontroller.app.stream.StreamToolReorder.move(order, id, -1)
					prefs.edit().putString("order", order.joinToString(",")).apply()
				}, modifier = Modifier.dpadTarget()) { Text("Up") }
				TextButton(onClick = {
					order = com.hdrdualcontroller.app.stream.StreamToolReorder.move(order, id, 1)
					prefs.edit().putString("order", order.joinToString(",")).apply()
				}, modifier = Modifier.dpadTarget()) { Text("Down") }
			}
		}
	}
}

private fun intensityLabel(level: Int): Int = when(level)
{
	0 -> R.string.preferences_dualsense_intensity_low
	1 -> R.string.preferences_dualsense_intensity_medium
	3 -> R.string.preferences_dualsense_intensity_max
	else -> R.string.preferences_dualsense_intensity_high
}

@Composable
private fun PerformanceOverlaySelector(mode: StreamOverlayMode, onSelect: (StreamOverlayMode) -> Unit)
{
	Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
		Text(stringResource(R.string.preferences_overlay_mode_title), style = MaterialTheme.typography.titleMedium)
		Text(stringResource(R.string.preferences_overlay_mode_summary), style = MaterialTheme.typography.bodyMedium,
			color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
		Row(Modifier.fillMaxWidth().horizontalRowFocus(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			listOf(
				StreamOverlayMode.OFF to R.string.preferences_overlay_mode_off,
				StreamOverlayMode.MINI to R.string.preferences_overlay_mode_mini,
				StreamOverlayMode.FULL to R.string.preferences_overlay_mode_full
			).forEach { (option, label) ->
				FilterChip(
					selected = mode == option,
					onClick = { onSelect(option) },
					label = { Text(stringResource(label)) },
					modifier = Modifier.dpadTarget())
			}
		}
	}
}

@Composable
private fun ClickItem(@DrawableRes icon: Int, @StringRes title: Int, summary: String, onClick: () -> Unit)
{
	ListItem(
		headlineContent = { Text(stringResource(title)) },
		supportingContent = { Text(summary) },
		leadingContent = { DrawableIcon(icon, null) },
		modifier = Modifier.clickable(onClick = onClick).dpadTarget())
}

@Composable
private fun SwitchItem(@DrawableRes icon: Int, @StringRes title: Int, @StringRes summary: Int, checked: Boolean, onChange: (Boolean) -> Unit)
{
	ListItem(
		headlineContent = { Text(stringResource(title)) },
		supportingContent = { Text(stringResource(summary)) },
		leadingContent = { DrawableIcon(icon, null) },
		trailingContent = { Switch(checked = checked, onCheckedChange = null) },
		modifier = Modifier.clickable { onChange(!checked) }.dpadTarget())
}

@Composable
private fun <T> ChoiceDialog(
	@StringRes title: Int,
	options: List<T>,
	selected: T,
	label: @Composable (T) -> String,
	onDismiss: () -> Unit,
	onSelect: (T) -> Unit
)
{
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(stringResource(title)) },
		text = {
			Column {
				options.forEach { option ->
					Row(
						Modifier.fillMaxWidth()
							.selectable(selected = option == selected, onClick = { onSelect(option); onDismiss() })
							.dpadTarget()
							.padding(vertical = 8.dp),
						verticalAlignment = Alignment.CenterVertically
					) {
						RadioButton(selected = option == selected, onClick = null)
						Text(label(option), Modifier.padding(start = 16.dp))
					}
				}
			}
		},
		confirmButton = {},
		dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.action_cancel)) } })
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun BitrateDialog(current: Int?, auto: Int, onDismiss: () -> Unit, onSave: (Int?) -> Unit)
{
	var text by remember { mutableStateOf(current?.toString() ?: "") }
    val context = LocalContext.current
    val prefs = remember(context) { Preferences(context) }
    var adaptive by remember { mutableStateOf(prefs.bitrateAdaptive) }
    val startHeight = prefs.resolution.value.removeSuffix("p").toIntOrNull() ?: 1080
    var adaptiveFloor by remember { mutableStateOf(prefs.adaptiveAwayResolutionFloor) }
    val floorOptions = com.hdrdualcontroller.app.stream.AwayResolutionLadder.supportedHeights
    val effectiveFloor = com.hdrdualcontroller.app.stream.AwayResolutionLadder.effectiveFloor(startHeight, adaptiveFloor)
    val ladderDescription = floorOptions.filter { it in effectiveFloor..startHeight }.reversed().joinToString(" → ") { it.toString() + "p" }
    var pendingHigh by remember { mutableStateOf<Int?>(null) }
    val high = pendingHigh
    if(high != null) {
        val cancelFocus = remember { FocusRequester() }
        AlertDialog(
            onDismissRequest = { pendingHigh = null },
            title = { Text("High bitrate confirmation") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(com.hdrdualcontroller.app.stream.ManualBitratePolicy.warning(high, prefs.bitrateHomeCapKbps)) } },
            confirmButton = {
                TextButton(onClick = {
                    prefs.bitrateHomeCapKbps = com.hdrdualcontroller.app.stream.ManualBitratePolicy.confirmedHomeMaximum(prefs.bitrateHomeCapKbps, high)
                    if(adaptive) prefs.adaptiveAwayResolutionFloor = adaptiveFloor
                    prefs.bitrateAdaptive = adaptive
                    onSave(high); onDismiss()
                }, modifier = Modifier.dpadTarget()) { Text("Use ${high / 1000} Mbps") }
            },
            dismissButton = {
                TextButton(onClick = { pendingHigh = null }, modifier = Modifier.focusRequester(cancelFocus).dpadTarget()) { Text(stringResource(R.string.action_cancel)) }
            })
        LaunchedEffect(high) { runCatching { cancelFocus.requestFocus() } }
        return
    }
    // Preserve all existing manual presets; add the requested quality rates to the same picker.
    val presets = (listOf(5000, 10000, 15000, 20000, 30000, 40000) +
        com.hdrdualcontroller.app.stream.ManualBitratePolicy.qualityPresetsKbps).distinct().sorted()
    AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(stringResource(R.string.preferences_bitrate_title)) },
		text = {
			Column(Modifier.verticalScroll(rememberScrollState())) {
				androidx.compose.foundation.layout.FlowRow(
					horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
					FilterChip(selected = !adaptive && text.isEmpty(), onClick = { adaptive = false; text = "" }, label = { Text(stringResource(R.string.preferences_bitrate_chip_auto)) }, modifier = Modifier.dpadTarget())
                    FilterChip(selected = adaptive, onClick = { adaptive = true; if(text.isEmpty()) text = (prefs.bitrateAutoLast.takeIf { it >= 2000 } ?: 20000).toString() }, label = { Text("Adaptive") }, modifier = Modifier.dpadTarget())
                    if(adaptive) FilterChip(selected = false, onClick = { adaptive = false }, label = { Text("Manual") }, modifier = Modifier.dpadTarget())
                }
                if(adaptive) {
                    Text("Away adaptive resolution", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(ladderDescription + " · automatically recovers upward", style = MaterialTheme.typography.bodySmall)
                    Text("Minimum requested resolution", style = MaterialTheme.typography.bodyMedium)
                    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        floorOptions.forEach { floor ->
                            FilterChip(selected = adaptiveFloor == floor, enabled = floor <= startHeight,
                                onClick = { adaptiveFloor = floor }, label = { Text(floor.toString() + "p") }, modifier = Modifier.dpadTarget())
                        }
                    }
                    Text("540p is the default; 360p is optional. Applies to the next PS5 Away stream. Video resolution is the upper limit; actual console output may differ.", style = MaterialTheme.typography.bodySmall)
                    if(adaptiveFloor > startHeight) Text("Selected floor exceeds Video resolution; the current ceiling will be used.", style = MaterialTheme.typography.bodySmall)
                    Text("Starting bitrate", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                }
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					for(p in presets)
						FilterChip(selected = text == p.toString(), onClick = { text = p.toString() }, label = { Text(stringResource(R.string.preferences_bitrate_chip_mbps, p / 1000)) }, modifier = Modifier.dpadTarget())
				}
				OutlinedTextField(
					value = text,
					onValueChange = { new -> text = new.filter { it.isDigit() }.take(6) },
					singleLine = true,
					modifier = Modifier.padding(top = 12.dp),
					label = { Text(stringResource(R.string.preferences_bitrate_custom)) },
					placeholder = { Text(stringResource(R.string.preferences_bitrate_auto, auto)) },
					supportingText = { Text(if(adaptive) "Starting bitrate; enables measured congestion feedback. Console controls live bitrate." else "2,000–100,000 kbps; empty = Auto. Above 50,000 requires confirmation.") },
					keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
			}
		},
		confirmButton = {
			TextButton(onClick = {
                    val value = text.toIntOrNull()?.let(prefs::validateBitrate)
                    if(com.hdrdualcontroller.app.stream.ManualBitratePolicy.requiresWarning(value))
                        pendingHigh = value
                    else {
                        if(adaptive && value != null) prefs.adaptiveAwayResolutionFloor = adaptiveFloor
                        prefs.bitrateAdaptive = adaptive && value != null
                        onSave(value); onDismiss()
                    }
                }, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.action_ok)) }
		},
		dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.action_cancel)) } })
}

/** NIXANI v39: Settings "Home upload speed (Mbps)". Empty = not set; accepts a decimal with "." or ",". */
@Composable
private fun HomeUploadDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit)
{
	var text by remember { mutableStateOf(current) }
	val valid = text.isBlank() || (text.trim().replace(',', '.').toDoubleOrNull()?.let { it > 0.0 && it <= 10000.0 } == true)
	AlertDialog(
		onDismissRequest = onDismiss,
		title = { Text(stringResource(R.string.preferences_home_upload_title)) },
		text = {
			OutlinedTextField(
				value = text,
				onValueChange = { text = it },
				singleLine = true,
				isError = !valid,
				placeholder = { Text(stringResource(R.string.preferences_home_upload_dialog_hint)) },
				supportingText = { Text("Leave empty for Auto. Enter your home upload speed for a manual cap. Auto learns available streaming bandwidth between sessions, not total ISP upload speed.") },
				keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
		},
		confirmButton = { TextButton(enabled = valid, onClick = { onSave(text.trim()) }, modifier = Modifier.dpadTarget()) { Text(if(text.isBlank()) "Use Auto" else stringResource(R.string.preferences_home_upload_save)) } },
		dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.preferences_home_upload_cancel)) } })
}


