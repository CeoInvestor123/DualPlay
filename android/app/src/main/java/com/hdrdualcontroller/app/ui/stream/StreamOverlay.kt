// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.stream

import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.input.key.onPreviewKeyEvent
import android.view.KeyEvent
import com.hdrdualcontroller.app.input.ControllerPinInput
import com.hdrdualcontroller.app.input.LoginPinEntry
import androidx.compose.runtime.key
import com.hdrdualcontroller.app.ui.main.DualSenseDiagnosticsContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.interaction.MutableInteractionSource
import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import com.hdrdualcontroller.app.dualsense.DualSenseCardMonitor
import com.hdrdualcontroller.app.ui.main.DualSenseStatusCard
import com.hdrdualcontroller.app.ui.main.DualSenseCardHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.input.ControllerLayout
import com.hdrdualcontroller.app.input.ControllerProfile
import com.hdrdualcontroller.app.input.LiveSnapshot
import com.hdrdualcontroller.app.ui.settings.ControllerMappingContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.lib.QuitReason
import com.hdrdualcontroller.app.session.StreamState
import com.hdrdualcontroller.app.session.StreamStateConnected
import com.hdrdualcontroller.app.session.StreamStateConnecting
import com.hdrdualcontroller.app.session.StreamStateCreateError
import com.hdrdualcontroller.app.session.StreamStatePsnError
import com.hdrdualcontroller.app.session.StreamStateIdle
import com.hdrdualcontroller.app.session.StreamStateLoginPinRequest
import com.hdrdualcontroller.app.session.StreamStateQuit
import com.hdrdualcontroller.app.stream.MetricHealth
import com.hdrdualcontroller.app.stream.OverlayLayoutPolicy
import com.hdrdualcontroller.app.ui.color
import com.hdrdualcontroller.app.stream.StreamErrorKind
import com.hdrdualcontroller.app.stream.StreamToolOrder
import com.hdrdualcontroller.app.stream.TransformMode
import com.hdrdualcontroller.app.ui.dpadTarget
import com.hdrdualcontroller.app.ui.theme.LocalAppearancePalette
import com.hdrdualcontroller.app.ui.theme.toComposeColor
import com.hdrdualcontroller.app.ui.rememberTelevision
import com.hdrdualcontroller.app.ui.tvActivate
import com.hdrdualcontroller.app.ui.tvConfirm

/** The live actions are provided only by a connected real stream; negotiation-bound settings are labelled next-session. */
class StreamQuickActions(
    val ps5: Boolean,
    val launchCodec: String,
    val launchBitrateKbps: Int,
    val pacingLive: Boolean,
    val hapticsEnabled: Boolean,
    val onPs: () -> Unit,
    val onHaptics: (Boolean) -> Unit,
    val onLatency: (com.hdrdualcontroller.app.stream.LatencyProfile) -> Unit,
    val onSleep: () -> Unit
)

/** Estado y acciones del panel de opciones del stream; la actividad lo posee y lo conecta con la sesión. */
class StreamOptions(
	val onScreenControls: Boolean,
	val touchpadOnly: Boolean,
	val microphone: Boolean,
	val displayMode: TransformMode,
	val controlsOpacityPercent: Int,
	val onOnScreenControls: (Boolean) -> Unit,
	val onTouchpadOnly: (Boolean) -> Unit,
	val onMicrophone: (Boolean) -> Unit,
	val onDisplayMode: (TransformMode) -> Unit,
	val onControlsOpacity: (Int) -> Unit,
	val controllerRoute: String = "android",
	val onRecoverController: (() -> Unit)? = null,
	val controllerRecoverStatus: String? = null,
	val gameplayVolumePercent: Int = 100,
	val onGameplayVolume: (Int) -> Unit = {},
	val pocketBlackoutAvailable: Boolean = false,
	val pocketBlackout: Boolean = false,
	val onPocketBlackout: (Boolean) -> Unit = {},
	val xrEnabled: Boolean = false,
	val xrOutputStatus: String = "",
	val onXrMode: (Boolean) -> Unit = {},
	val autoTuneStatus: String = "",
	val onAutoTune: (() -> Unit)? = null,
	val onApplyAutoTune: (() -> Unit)? = null,
    val quick: StreamQuickActions? = null
)

class StreamXrInfo(
	val enabled: Boolean,
	val insetHorizontalDp: Int,
	val insetVerticalDp: Int,
	val lowGlare: Boolean,
	val pocketVeil: Boolean,
	val onPocketWake: () -> Unit
)

@Composable
fun StreamOverlay(
	consoleName: String,
	state: StreamState,
	panelOpen: Boolean,
	onPanelOpenChange: (Boolean) -> Unit,
	options: StreamOptions,
	onReconnect: () -> Unit,
	onQuit: () -> Unit,
	onSubmitPin: (String) -> Unit,
	connectNote: String? = null,
    onEndSession: () -> Unit = onQuit,
	status: StreamStatusInfo? = null, // NIXANI: status overlay
	mapping: StreamMappingInfo? = null, // NIXANI v29: button mapping sheet
	pip: StreamPipInfo? = null, // NIXANI v34: picture-in-picture button
	autoPause: StreamAutoPauseInfo? = null, // NIXANI v37: Paused screen
	lightbar: StreamLightbarInfo? = null, // NIXANI lightbar
	controllerStatus: DualSenseCardMonitor.State = DualSenseCardMonitor.State(),
	xr: StreamXrInfo? = null,
)
{
    val overlayContext = LocalContext.current
    val overlayPrefs = remember(overlayContext) { Preferences(overlayContext) }
    var categorized by remember(overlayPrefs) { mutableStateOf(overlayPrefs.statusOverlayCategorized) }
	Box(Modifier.fillMaxSize())
	{
		// NIXANI: status overlay; drawn under the options panel. Only the box itself takes touches (tap = next size,
		// long-press = next corner); everything around it still reaches the on-screen controls.
		if(status != null && status.visible && state is StreamStateConnected)
		{
			val xrInsetH = (xr?.insetHorizontalDp ?: 0).dp
			val xrInsetV = (xr?.insetVerticalDp ?: 0).dp
			val overlayCorner = com.hdrdualcontroller.app.stream.OverlayLayoutPolicy.displayCorner(status.corner, panelOpen)
			if(status.mini)
			{
				val miniTop = com.hdrdualcontroller.app.stream.OverlayLayoutPolicy.miniAtTop(overlayCorner)
                if(categorized) {
                    CategorizedMini(status, Modifier.align(if(miniTop) Alignment.TopCenter else Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = xrInsetH + 8.dp, vertical = xrInsetV + 4.dp))
                } else StreamMiniBar(
					text = com.hdrdualcontroller.app.stream.MiniOverlayFormat.compactBar(status.miniBar.ifBlank { status.miniLines.joinToString(" | ") }),
					onTap = status.onToggle,
					onLongPress = status.onMoveCorner,
					lowGlare = xr?.lowGlare == true,
					modifier = Modifier
						.align(if(miniTop) Alignment.TopCenter else Alignment.BottomCenter)
						.windowInsetsPadding(WindowInsets.safeDrawing)
						.padding(horizontal = xrInsetH, vertical = xrInsetV)
						.padding(horizontal = 8.dp, vertical = if(miniTop) 0.dp else 7.dp))
			}
			else
			{
				val geometry = OverlayLayoutPolicy.statusGeometry(status.size, rememberTelevision(),
					LocalConfiguration.current.screenWidthDp - 2 * (xr?.insetHorizontalDp ?: 0))
				val overlayMod = Modifier
					.align(when(overlayCorner) { 1 -> Alignment.TopEnd; 2 -> Alignment.BottomEnd; 3 -> Alignment.BottomStart; else -> Alignment.TopStart })
					.windowInsetsPadding(WindowInsets.safeDrawing)
					.padding(horizontal = xrInsetH, vertical = xrInsetV)
					.padding(geometry.outerPaddingDp.dp)
				StreamStatusPanel(
					lines = if(status.size == 0) status.compactLines else status.lines,
					size = status.size,
					geometry = geometry,
					ratings = status.ratings,
					controllerStatus = controllerStatus,
					onTap = status.onCycleSize,
					onLongPress = status.onMoveCorner,
					lowGlare = xr?.lowGlare == true,
					modifier = overlayMod)
			}
		}

		// Quick Settings gear: long-press and drag along the edges; position is saved across streams.
		if(state is StreamStateConnected && !panelOpen && mapping?.visible != true && lightbar?.visible != true)
		{
			val context = LocalContext.current
			val prefs = remember { Preferences(context) }
			var gearCorner by remember { mutableStateOf(prefs.gearButtonCorner) }
			var gearX by remember { mutableStateOf(prefs.gearButtonX) }
			var gearY by remember { mutableStateOf(prefs.gearButtonY) }
			androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
				val density = androidx.compose.ui.platform.LocalDensity.current
				val buttonPx = with(density) { 48.dp.toPx() }
				val widthPx = with(density) { maxWidth.toPx() }
				val heightPx = with(density) { maxHeight.toPx() }
				val insetH = with(density) { (8 + (xr?.insetHorizontalDp ?: 0)).dp.toPx() }
				val insetV = with(density) { (8 + (xr?.insetVerticalDp ?: 0)).dp.toPx() }
				val resolved = com.hdrdualcontroller.app.stream.GearButtonPosition.resolve(
					com.hdrdualcontroller.app.stream.GearButtonPosition.Saved(gearCorner, gearX, gearY),
					widthPx, heightPx, buttonPx, insetH, insetV, insetH, insetV)
				IconButton(
					onClick = { onPanelOpenChange(true) },
					modifier = Modifier
						.offset { androidx.compose.ui.unit.IntOffset(resolved.x.toInt(), resolved.y.toInt()) }
						.size(48.dp)
						.alpha(0.85f)
						.pointerInput(widthPx, heightPx, insetH, insetV) {
							detectDragGesturesAfterLongPress(
								onDrag = { change, drag ->
									change.consume()
									val base = com.hdrdualcontroller.app.stream.GearButtonPosition.resolve(
										com.hdrdualcontroller.app.stream.GearButtonPosition.Saved(gearCorner, gearX, gearY),
										widthPx, heightPx, buttonPx, insetH, insetV, insetH, insetV)
									val next = com.hdrdualcontroller.app.stream.GearButtonPosition.clamp(
										base.x + drag.x, base.y + drag.y, widthPx, heightPx, buttonPx, insetH, insetV, insetH, insetV)
									gearX = next.x
									gearY = next.y
									gearCorner = com.hdrdualcontroller.app.stream.GearButtonPosition.snapCorner(next.x, next.y, widthPx, heightPx)
								},
								onDragEnd = {
									prefs.gearButtonCorner = gearCorner
									prefs.gearButtonX = gearX
									prefs.gearButtonY = gearY
								}
							)
						}
						.dpadTarget(androidx.compose.foundation.shape.CircleShape)
				) {
					Icon(
						painterResource(R.drawable.ic_settings), stringResource(R.string.stream_overlay_open),
						tint = Color.White)
				}
			}
		}

		if(state is StreamStateConnecting || state is StreamStateIdle)
			ConnectingScreen(consoleName, onCancel = onQuit, note = connectNote)

		if(panelOpen && state is StreamStateConnected && autoPause == null)
			OptionsPanel(options, onClose = { onPanelOpenChange(false) }, onQuit = onEndSession, status = status, mapping = mapping, pip = pip, lightbar = lightbar, controllerStatus = controllerStatus, xr = xr,
                categorized = categorized, onCategorizedChange = {
                    overlayPrefs.statusOverlayCategorized = it
                    categorized = it
                })

		// Mapping and lightbar open inside the options panel. These sheets remain only if the panel is not showing them.
		if(mapping != null && mapping.visible && !panelOpen && state is StreamStateConnected)
			MappingSheet(mapping)

		if(lightbar != null && lightbar.visible && !panelOpen && state is StreamStateConnected)
			LightbarSheet(lightbar)

		// NIXANI v37: auto-pause screen; over the stream and the panels, under the error dialogs
		if(autoPause != null && state is StreamStateConnected)
			AutoPauseScreen(autoPause)

		when(state)
		{
			is StreamStateQuit -> if(state.reason.isError)
				ErrorDialog(
					kind = StreamErrorKind.fromQuitReason(state.reason.value),
					detail = errorDetail(state.reason, state.reasonString),
					onReconnect = onReconnect, onQuit = onQuit)
			is StreamStateCreateError ->
				ErrorDialog(
					kind = StreamErrorKind.GENERIC,
					detail = state.error.errorCode.toString(),
					onReconnect = null, onQuit = onQuit)
			is StreamStatePsnError -> // NIXANI
				ErrorDialog(
					kind = StreamErrorKind.GENERIC,
					detail = state.message,
					onReconnect = onReconnect, onQuit = onQuit)
			is StreamStateLoginPinRequest -> key(state) { PinDialog(state.pinIncorrect, onSubmitPin, onQuit) }
			else -> {}
		}

		if(xr?.pocketVeil == true)
			XrPocketVeil(onWake = xr.onPocketWake)
	}
}

private fun errorDetail(reason: QuitReason, reasonString: String?)
	= reason.toString() + (if(reasonString != null) " — $reasonString" else "")

@Composable
private fun ConnectingScreen(consoleName: String, onCancel: () -> Unit, note: String? = null)
{
    var elapsed by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        val started = android.os.SystemClock.elapsedRealtime()
        while(true) {
            elapsed = (android.os.SystemClock.elapsedRealtime() - started) / 1000
            kotlinx.coroutines.delay(250)
        }
    }
	Column(
		Modifier
			.fillMaxSize()
			.background(Color.Black)
			// Absorbe los toques para que no lleguen a los controles de pantalla mientras conecta.
			.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
			.windowInsetsPadding(WindowInsets.safeDrawing),
		horizontalAlignment = Alignment.CenterHorizontally,
		verticalArrangement = Arrangement.Center
	) {
		CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        Text("%d:%02d".format(elapsed / 60, elapsed % 60), color = Color.White,
            modifier = Modifier.padding(top = 12.dp))
		Text(
			stringResource(R.string.stream_connecting_to, consoleName),
			style = MaterialTheme.typography.titleMedium, color = Color.White,
			textAlign = TextAlign.Center, modifier = Modifier.padding(top = 24.dp))
		if(!note.isNullOrBlank())
			Text(note, style = MaterialTheme.typography.bodyMedium, color = Color.White,
				textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp, start = 32.dp, end = 32.dp))
		Text(
			stringResource(R.string.stream_connecting_hint),
			style = MaterialTheme.typography.bodyMedium, color = Color(0xFFB4C2D6),
			textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp, start = 32.dp, end = 32.dp))
		OutlinedButton(onClick = onCancel, modifier = Modifier.padding(top = 24.dp).heightIn(min = 48.dp).dpadTarget()) {
			Text(stringResource(R.string.action_cancel))
		}
	}
}

@OptIn(ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun OptionsPanel(options: StreamOptions, onClose: () -> Unit, onQuit: () -> Unit, status: StreamStatusInfo? = null, mapping: StreamMappingInfo? = null, pip: StreamPipInfo? = null, lightbar: StreamLightbarInfo? = null, controllerStatus: DualSenseCardMonitor.State, xr: StreamXrInfo? = null,
    categorized: Boolean, onCategorizedChange: (Boolean) -> Unit)
{
	// Toque fuera del panel = cerrar.
	Box(
		Modifier
			.fillMaxSize()
			.background(Color(0x33000000))
			.focusProperties { canFocus = false }
			.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose))
	val configuration = LocalConfiguration.current
	val landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
	val isTv = rememberTelevision()
	val doneFocus = remember { FocusRequester() }
	val firstActionFocus = remember { FocusRequester() }
	var controllerDetails by remember { mutableStateOf(false) }
	var section by remember { mutableStateOf(StreamOptionsSection.QUICK) }
    val mappingFocus = remember { FocusRequester() }
    val lightFocus = remember { FocusRequester() }
    val sleepFocus = remember { FocusRequester() }
    val colorFocus = remember { FocusRequester() }
    val timingFocus = remember { FocusRequester() }
    val disconnectFocus = remember { FocusRequester() }
    val moreFocus = remember { FocusRequester() }
    var returnFocus by remember { mutableStateOf(firstActionFocus) }
    var sectionFromMore by remember { mutableStateOf(false) }
    fun openSection(next: StreamOptionsSection, focus: FocusRequester) {
        returnFocus = focus
        sectionFromMore = false
        section = next
    }
	fun stepBack() {
		when {
			mapping?.visible == true -> mapping.onClose()
			lightbar?.visible == true -> lightbar.onClose()
			controllerDetails -> controllerDetails = false
			sectionFromMore -> {
                sectionFromMore = false; section = StreamOptionsSection.MORE
            }
            section != StreamOptionsSection.QUICK -> section = StreamOptionsSection.QUICK
			else -> onClose()
		}
	}
	DisposableEffect(mapping?.visible) {
		val shown = mapping?.visible == true
		if(shown) mapping?.onShown?.invoke()
		onDispose { if(shown) mapping?.onHidden?.invoke() }
	}
	DisposableEffect(lightbar?.visible) {
		val shown = lightbar?.visible == true
		if(shown) lightbar?.onShown?.invoke()
		onDispose { if(shown) lightbar?.onHidden?.invoke() }
	}
	BackHandler { stepBack() }
	val currentBack by rememberUpdatedState(newValue = { stepBack(); true })
	DisposableEffect(controllerDetails, section, mapping?.visible, lightbar?.visible) {
		StreamOptionsNav.nested = controllerDetails || section != StreamOptionsSection.QUICK ||
			mapping?.visible == true || lightbar?.visible == true
		StreamOptionsNav.onBack = { currentBack() }
		onDispose {
			StreamOptionsNav.nested = false
			StreamOptionsNav.onBack = null
		}
	}
	LaunchedEffect(isTv, controllerDetails, section, mapping?.visible, lightbar?.visible) {
		if(isTv && !controllerDetails) {
			// The root action disappears when a submenu opens. Never request an
			// unattached requester; the persistent header is the submenu entry point.
			val target = if(section == StreamOptionsSection.QUICK && lightbar?.visible != true && mapping?.visible != true) returnFocus else doneFocus
			runCatching { target.requestFocus() }
		}
	}
	val xrInsetH = (xr?.insetHorizontalDp ?: 0).dp
	val xrInsetV = (xr?.insetVerticalDp ?: 0).dp
	val panelContext = LocalContext.current
	val panelPrefs = remember { Preferences(panelContext) }
	var layout by remember { mutableStateOf(panelPrefs.streamQuickLayout) }
    val centerQuick = layout == 1 && section == StreamOptionsSection.QUICK && mapping?.visible != true && lightbar?.visible != true && !controllerDetails
	val sidePanel = isTv || landscape
	Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = xrInsetH, vertical = xrInsetV),
		contentAlignment = when {
			layout == 1 -> Alignment.Center
            sidePanel && layout == 0 -> Alignment.CenterStart
			sidePanel -> Alignment.CenterEnd
			else -> Alignment.BottomCenter
		})
	{
		Surface(
			modifier = Modifier
				.then(if(centerQuick) Modifier.fillMaxWidth(if(sidePanel) 0.70f else 0.96f).fillMaxHeight(0.68f) else if(sidePanel) Modifier.fillMaxWidth(if(mapping?.visible == true || layout == 1) 0.62f else 0.36f).fillMaxHeight() else Modifier.fillMaxWidth().fillMaxHeight(0.65f))
				.padding(8.dp)
				.focusProperties { exit = { FocusRequester.Cancel } }
				.focusGroup()
				// Absorb outside taps without introducing an invisible focus target.
				.focusProperties { canFocus = false }
				.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
			shape = RoundedCornerShape(24.dp),
			color = if(xr?.lowGlare == true) Color(0xCC000000) else com.hdrdualcontroller.app.ui.theme.LocalAppearancePalette.current.overlay.toComposeColor().copy(alpha = 0.78f),
			contentColor = MaterialTheme.colorScheme.onSurface,
			tonalElevation = 6.dp
		) {
			// Desplazable: en horizontal la pantalla es baja y el contenido podría no caber.
			Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp))
			{
				Row(verticalAlignment = Alignment.CenterVertically)
				{
					Text(
						if(mapping?.visible == true) "Controller mapping" else if(lightbar?.visible == true) "Lightbar" else if(controllerDetails) stringResource(R.string.first_sin_controller_details) else when(section) {
							StreamOptionsSection.PICTURE -> "Picture size"
							StreamOptionsSection.AUDIO -> "Audio"
                            StreamOptionsSection.COLOR -> stringResource(R.string.stream_color_mode)
                            StreamOptionsSection.TIMING -> stringResource(R.string.stream_bitrate_latency)
                            StreamOptionsSection.SLEEP -> "Sleep console"
                            StreamOptionsSection.DISCONNECT -> stringResource(R.string.stream_disconnect)
							StreamOptionsSection.MORE -> stringResource(R.string.title_settings)
							StreamOptionsSection.QUICK -> stringResource(R.string.stream_options_title)
						},
						style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
					TextButton(onClick = { stepBack() }, modifier = Modifier.heightIn(min = 48.dp).focusRequester(doneFocus).tvConfirm { stepBack() }.dpadTarget()) { Text(stringResource(if(mapping?.visible == true || lightbar?.visible == true || controllerDetails || section != StreamOptionsSection.QUICK) R.string.action_back else R.string.action_done)) }
				}

                Column(Modifier.weight(1f, fill = false).verticalScroll(key(controllerDetails, section, mapping?.visible, lightbar?.visible) { rememberScrollState() })) {
				if(mapping?.visible == true) {
					ControllerMappingContent(Preferences(panelContext), live = mapping.live, onChanged = mapping.onChanged, streamSheet = true, doneFocus = doneFocus)
				} else if(controllerDetails) {
					Column(Modifier.fillMaxWidth()) {
						DualSenseDiagnosticsContent(controllerStatus, requestInitialFocus = isTv)
					}
				} else if(lightbar?.visible == true) {
					LightbarPanelBody()
				} else if(section == StreamOptionsSection.QUICK) {
                    val quick = options.quick
                    val lightbarState by com.hdrdualcontroller.app.dualsense.LightbarController.state.collectAsState()
                    val moreLabel = stringResource(R.string.action_more)
                    val psLabel = stringResource(R.string.ps_button_ps)
                    val colorLabel = stringResource(R.string.stream_color_mode)
                    val timingLabel = stringResource(R.string.stream_bitrate_latency)
                    val disconnectLabel = stringResource(R.string.stream_disconnect)
                    val actions = buildList {
                        add(QuickMenuAction("Resume", "▶", focus = firstActionFocus, click = onClose))
                        if(quick != null) add(QuickMenuAction(psLabel, "PS", click = quick.onPs))
                        add(QuickMenuAction("Mic " + if(options.microphone) "on" else "off", "Mic",
                            color = if(options.microphone) Color(0xFF55E69C) else Color(0xFFFF7777),
                            click = { options.onMicrophone(!options.microphone) }))
                        if(status != null) add(QuickMenuAction("Performance", if(!status.visible) "Off" else if(status.mini) "Mini" else "Full",
                            click = status.onMini, hold = status.onToggle))
                        if(quick != null) {
                            add(QuickMenuAction(colorLabel, "HDR", focus = colorFocus,
                                click = { openSection(StreamOptionsSection.COLOR, colorFocus) }))
                            add(QuickMenuAction(timingLabel, "BT", focus = timingFocus,
                                click = { openSection(StreamOptionsSection.TIMING, timingFocus) }))
                            add(QuickMenuAction("Haptics", if(quick.hapticsEnabled) "On" else "Off", click = { quick.onHaptics(!quick.hapticsEnabled) }))
                            add(QuickMenuAction("Lightbar", if(lightbarState.enabled) "On" else "Off", focus = lightFocus,
                                click = { returnFocus = lightFocus; lightbar?.onOpen?.invoke() },
                                hold = { com.hdrdualcontroller.app.dualsense.LightbarController.setEnabled(!lightbarState.enabled) }))
                        }
                        if(mapping != null) add(QuickMenuAction("Mapping", "Pad", focus = mappingFocus,
                            click = { returnFocus = mappingFocus; mapping.onOpen() }))
                        if(quick != null) add(QuickMenuAction("Sleep console", "Zz", focus = sleepFocus,
                            click = { openSection(StreamOptionsSection.SLEEP, sleepFocus) }))
                        add(QuickMenuAction(disconnectLabel, "×", focus = disconnectFocus,
                            click = { openSection(StreamOptionsSection.DISCONNECT, disconnectFocus) }))
                        add(QuickMenuAction(moreLabel, "⋯", focus = moreFocus,
                            click = { openSection(StreamOptionsSection.MORE, moreFocus) }))
                    }
                    if(centerQuick) {
                        val count = if(sidePanel) 4 else 3
                        actions.chunked(count).forEach { row ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { action -> QuickActionTile(action, Modifier.weight(1f), true) }
                                repeat(count - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else actions.forEach { QuickActionTile(it, Modifier.fillMaxWidth(), false) }
                } else if(section == StreamOptionsSection.COLOR) {
                    options.quick?.let { QuickColorControls(panelPrefs, it) }
                } else if(section == StreamOptionsSection.TIMING) {
                    options.quick?.let { QuickTimingControls(panelPrefs, it) }
                } else if(section == StreamOptionsSection.SLEEP) {
                    Text("Put the connected console into Rest Mode? The Remote Play session will end if the console accepts the request.")
                    QuickRow("Cancel") { stepBack() }
                    QuickRow("Confirm sleep") { options.quick?.onSleep?.invoke(); onClose() }
                } else if(section == StreamOptionsSection.DISCONNECT) {
                    Text(stringResource(R.string.stream_disconnect_message))
                    QuickRow(stringResource(R.string.action_cancel)) { stepBack() }
                    QuickRow(stringResource(R.string.stream_confirm_disconnect), onClick = onQuit)
                } else if(section == StreamOptionsSection.PICTURE) {
                    PictureControls(options)
                } else if(section == StreamOptionsSection.AUDIO) {
                    AudioControls(options)
                } else {
                    // Keep the compact root menu; restore connected-session controls here.
                    options.quick?.let { quick ->
                        QuickRow(stringResource(R.string.ps_button_ps), onClick = quick.onPs)
                        QuickRow(stringResource(R.string.stream_color_mode)) {
                            sectionFromMore = true; section = StreamOptionsSection.COLOR
                        }
                        QuickRow(stringResource(R.string.stream_bitrate_latency)) {
                            sectionFromMore = true; section = StreamOptionsSection.TIMING
                        }
                    }
                    QuickRow(stringResource(R.string.stream_disconnect)) {
                        sectionFromMore = true; section = StreamOptionsSection.DISCONNECT
                    }
                    if(status != null) {
                        Text(stringResource(R.string.stream_mini_style), style = MaterialTheme.typography.labelLarge)
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(selected = !categorized, onClick = { onCategorizedChange(false) },
                                label = { Text(stringResource(R.string.stream_mini_top_bar)) }, modifier = Modifier.dpadTarget())
                            FilterChip(selected = categorized, onClick = { onCategorizedChange(true) },
                                label = { Text(stringResource(R.string.stream_mini_categorized)) }, modifier = Modifier.dpadTarget())
                        }
                    }
                    PictureControls(options)
                    AudioControls(options)
                    QuickRow(if(options.xrEnabled) "XR glasses: On" else "XR glasses: Off") { options.onXrMode(!options.xrEnabled) }
                    if(options.xrEnabled) Text(options.xrOutputStatus, style = MaterialTheme.typography.bodySmall)
                    if(mapping != null) QuickRow("Controller mapping", onClick = mapping.onOpen)
                    if(lightbar != null) QuickRow("Lightbar settings", onClick = lightbar.onOpen)
                    var gearDialog by remember { mutableStateOf(false) }
                    QuickRow("Gear button position") { gearDialog = true }
                    if(gearDialog) AlertDialog(onDismissRequest = { gearDialog = false },
                        title = { Text("Gear button position") },
                        text = { Column { GearPositionControls() } },
                        confirmButton = { TextButton(onClick = { gearDialog = false }, modifier = Modifier.dpadTarget()) { Text("Done") } })
                    Text("Quick menu layout")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf("Left", "Center", "Right").forEachIndexed { index, label ->
                            FilterChip(selected = layout == index, onClick = {
                                layout = index; panelPrefs.streamQuickLayout = index
                                if(index != 1) panelPrefs.streamPanelOnLeft = index == 0
                            }, label = { Text(label) }, modifier = Modifier.weight(1f).dpadTarget())
                        }
                    }
                    QuickRow("Controller diagnostics") { controllerDetails = true }
                    PanelToggles(options)
					DualSenseStatusCard(controllerStatus, Modifier.fillMaxWidth().padding(top = 8.dp).height(DualSenseCardHeight), onOpenDiagnostics = { controllerDetails = true })
					PanelPicture(options, status, mapping, pip, lightbar)
				}
                }
			}
		}
	}
}

@Composable
private fun QuickColorControls(prefs: Preferences, quick: StreamQuickActions) {
    var codec by remember { mutableStateOf(prefs.codec) }
    var forceHdr by remember { mutableStateOf(prefs.forceHdr) }
    if(!quick.ps5) {
        Text("PS4 uses H.264 SDR. No color negotiation change is available.")
        return
    }
    val selected = if(forceHdr) Preferences.Codec.CODEC_H265_HDR else codec
    Text("Current stream: " + quick.launchCodec)
    Text("Codec and HDR negotiation apply when starting a new stream. No restart is triggered.", style = MaterialTheme.typography.bodySmall)
    val codes = listOf(Preferences.Codec.CODEC_H264, Preferences.Codec.CODEC_H265, Preferences.Codec.CODEC_H265_HDR)
    codes.forEach { value ->
        val title = when(value) {
            Preferences.Codec.CODEC_H264 -> "SDR · H.264"
            Preferences.Codec.CODEC_H265 -> "SDR · HEVC"
            Preferences.Codec.CODEC_H265_HDR -> "HDR10 · HEVC"
        }
        FilterChip(selected = selected == value, onClick = {
            // An explicit SDR selection must not be silently overridden by Force HDR.
            if(value != Preferences.Codec.CODEC_H265_HDR) { forceHdr = false; prefs.forceHdr = false }
            codec = value
            prefs.codec = value
        }, label = { Text(title) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget())
    }
}

@Composable
private fun QuickTimingControls(prefs: Preferences, quick: StreamQuickActions) {
    var requested by remember { mutableStateOf(prefs.bitrate) }
    var adaptive by remember { mutableStateOf(prefs.bitrateAdaptive) }
    var quality by remember { mutableStateOf(prefs.bitrateQualityPriority) }
    var pendingHigh by remember { mutableStateOf<Int?>(null) }
    val context = LocalContext.current
    var profile by remember { mutableStateOf(com.hdrdualcontroller.app.stream.LatencyProfile.fromId(context.getSharedPreferences("streamTools", 0).getInt("pacing", 0))) }
    val high = pendingHigh
    if(high != null) {
        val cancelFocus = remember { FocusRequester() }
        Text("High bitrate confirmation", style = MaterialTheme.typography.titleMedium)
        Text(com.hdrdualcontroller.app.stream.ManualBitratePolicy.warning(high, prefs.bitrateHomeCapKbps))
        QuickRow("Cancel", Modifier.focusRequester(cancelFocus)) { pendingHigh = null }
        QuickRow("Use ${high / 1000} Mbps") {
            prefs.bitrateHomeCapKbps = com.hdrdualcontroller.app.stream.ManualBitratePolicy.confirmedHomeMaximum(prefs.bitrateHomeCapKbps, high)
            prefs.bitrateAdaptive = false
            adaptive = false
            prefs.bitrate = high
            requested = prefs.bitrate
            pendingHigh = null
        }
        LaunchedEffect(high) { runCatching { cancelFocus.requestFocus() } }
        return
    }
    Text("Current launch request: ${quick.launchBitrateKbps / 1000f} Mbps")
    Text("Bitrate changes apply to the next new stream; received bitrate is shown in the performance overlay.", style = MaterialTheme.typography.bodySmall)
    QuickRow(if(requested == null) "Auto bitrate ✓" else "Select Auto bitrate") {
        prefs.bitrateAdaptive = false; adaptive = false
        prefs.bitrate = null; requested = null
    }
    if(requested == null) {
        QuickRow(if(quality) "Quality-priority Auto: On" else "Quality-priority Auto: Off") {
            quality = !quality; prefs.bitrateQualityPriority = quality
        }
    }
    val presets = (listOf(10000, 15000, 20000, 25000, 30000) +
        com.hdrdualcontroller.app.stream.ManualBitratePolicy.qualityPresetsKbps).distinct().sorted()
    presets.forEach { kbps ->
        FilterChip(selected = !adaptive && requested == kbps, onClick = {
            if(com.hdrdualcontroller.app.stream.ManualBitratePolicy.requiresWarning(kbps)) pendingHigh = kbps
            else { prefs.bitrateAdaptive = false; adaptive = false; prefs.bitrate = kbps; requested = prefs.bitrate }
        }, label = { Text("Manual ${kbps / 1000} Mbps" +
            if(com.hdrdualcontroller.app.stream.ManualBitratePolicy.requiresWarning(kbps)) " · Experimental" else "") }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget())
    }
    if(requested != null && (adaptive || requested !in presets))
        Text("Saved ${if(adaptive) "adaptive" else "manual"} request: ${requested!! / 1000f} Mbps")
    Text("Latency profile" + if(quick.pacingLive) " · Live" else " · Next session", style = MaterialTheme.typography.titleMedium)
    com.hdrdualcontroller.app.stream.LatencyProfile.entries.forEach { value ->
        FilterChip(selected = profile == value, onClick = { profile = value; quick.onLatency(value) },
            label = { Text(value.title) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).dpadTarget())
    }
    Text(profile.detail, style = MaterialTheme.typography.bodySmall)
    Text("Does not change controller polling, audio buffering, resolution, HDR or FSR.", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun GearPositionControls()
{
	val context = LocalContext.current
	val prefs = remember { Preferences(context) }
	var corner by remember { mutableStateOf(prefs.gearButtonCorner) }
	Text("Gear button position", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
	Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		listOf(
			com.hdrdualcontroller.app.stream.GearButtonPosition.TOP_LEFT,
			com.hdrdualcontroller.app.stream.GearButtonPosition.TOP_RIGHT,
			com.hdrdualcontroller.app.stream.GearButtonPosition.BOTTOM_LEFT,
			com.hdrdualcontroller.app.stream.GearButtonPosition.BOTTOM_RIGHT
		).forEach { value ->
			FilterChip(
				selected = corner == value,
				onClick = {
					corner = value
					prefs.gearButtonCorner = value
					prefs.gearButtonX = Float.NaN
					prefs.gearButtonY = Float.NaN
				},
				label = { Text(com.hdrdualcontroller.app.stream.GearButtonPosition.label(value)) },
				modifier = Modifier.dpadTarget())
		}
		FilterChip(selected = false, onClick = {
			corner = com.hdrdualcontroller.app.stream.GearButtonPosition.TOP_LEFT
			prefs.gearButtonCorner = corner
			prefs.gearButtonX = Float.NaN
			prefs.gearButtonY = Float.NaN
		}, label = { Text("Reset") }, modifier = Modifier.dpadTarget())
	}
}

private data class QuickMenuAction(
    val label: String, val glyph: String, val color: Color? = null,
    val focus: FocusRequester? = null, val click: () -> Unit, val hold: (() -> Unit)? = null
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickActionTile(action: QuickMenuAction, modifier: Modifier, circular: Boolean) {
    val tint = action.color ?: MaterialTheme.colorScheme.onSurface
    val target = modifier.then(action.focus?.let { Modifier.focusRequester(it) } ?: Modifier)
        .dpadTarget(RoundedCornerShape(14.dp))
        .onPreviewKeyEvent { event ->
            val key = event.nativeKeyEvent
            if(key.keyCode in listOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A)) {
                if(key.action == KeyEvent.ACTION_UP && !key.isCanceled) {
                    if(action.hold != null && key.eventTime - key.downTime >= 500L) action.hold.invoke() else action.click()
                }
                true
            } else false
        }
        .combinedClickable(role = Role.Button, onClick = action.click, onLongClick = action.hold)
        .padding(6.dp)
    if(circular) {
        Column(target, horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(52.dp).background(tint.copy(alpha = 0.15f), CircleShape)
                .border(1.dp, tint.copy(alpha = 0.65f), CircleShape), contentAlignment = Alignment.Center) {
                Text(action.glyph, color = tint, fontWeight = FontWeight.Bold)
            }
            Text(action.label, color = tint, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
        }
    } else {
        Row(target.heightIn(min = 42.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(action.glyph, color = tint, fontWeight = FontWeight.Bold, modifier = Modifier.widthIn(min = 48.dp))
            Text(action.label, color = tint, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
private fun QuickRow(label: String, modifier: Modifier = Modifier, onClick: () -> Unit)
{
	TextButton(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = 52.dp).tvConfirm(onClick = onClick).dpadTarget()) {
		Text(label, modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium)
	}
}

@Composable
private fun PanelToggles(options: StreamOptions)
{
    if(!rememberTelevision()) {
	    SwitchRow(stringResource(R.string.stream_on_screen_controls), options.onScreenControls, onChange = options.onOnScreenControls)
	    SwitchRow(stringResource(R.string.stream_touchpad_only), options.touchpadOnly, onChange = options.onTouchpadOnly)
    }
	if(options.onRecoverController != null) {
		val routeLabel = when(options.controllerRoute) {
			"game" -> R.string.stream_controller_route_game
			"bridge" -> R.string.stream_controller_route_bridge
			"paused" -> R.string.stream_controller_route_paused
			else -> R.string.stream_controller_route_android
		}
		Text(stringResource(routeLabel), style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
		OutlinedButton(
			onClick = options.onRecoverController,
			modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
				.tvConfirm(onClick = options.onRecoverController)
				.dpadTarget()) {
			Text(stringResource(R.string.stream_controller_recover))
		}
		options.controllerRecoverStatus?.let { status ->
			Text(status, style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 6.dp).dpadTarget())
		}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelPicture(options: StreamOptions, status: StreamStatusInfo? = null, mapping: StreamMappingInfo? = null, pip: StreamPipInfo? = null, lightbar: StreamLightbarInfo? = null)
{
	val prefs = LocalContext.current.getSharedPreferences("streamTools", 0)
    val defaults = StreamToolOrder.current
    var order by remember {
        mutableStateOf(StreamToolOrder.resolve(prefs.getString("order", null)?.split(",")?.filter { it.isNotBlank() }))
    }
    var showBreak by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("breaks", false)) }
    val boxes = remember { mutableMapOf<String, androidx.compose.ui.geometry.Rect>() }
    var moving by remember { mutableStateOf<String?>(null) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp).pointerInput(Unit) {
        var start = order
        var point = androidx.compose.ui.geometry.Offset.Zero
        detectDragGesturesAfterLongPress(
            onDragStart = { p ->
                start = order
                point = p
                moving = boxes.entries.firstOrNull { it.value.contains(p) }?.key
                if (moving != null) haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
            },
            onDragCancel = { order = start; moving = null },
            onDragEnd = {
                prefs.edit().putString("order", order.joinToString(",")).apply()
                moving = null
            }
        ) { _, delta ->
            point += delta
            val from = moving
            val to = boxes.entries.firstOrNull { it.value.contains(point) }?.key
            if (from != null && to != null && to != from) {
                val updated = order.toMutableList()
                val index = updated.indexOf(to)
                updated.remove(from)
                updated.add(index, from)
                order = updated
            }
        }
    }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        order.filterNot { it == "mapping" || it == "lightbar" }.forEach { id -> key(id) {
            DisposableEffect(id) { onDispose { boxes.remove(id) } }
            val toolMod = Modifier.heightIn(min = 48.dp).dpadTarget().onPlaced { boxes[id] = it.boundsInParent() }
                .alpha(if (moving == id) 0.55f else 1f)
            when(id) {
                "break" -> FilterChip(selected = showBreak, onClick = { showBreak = !showBreak },
                    label = { Text("BREAK") }, modifier = toolMod)
                "status" -> { if(status != null)
				FilterChip(
					selected = status.visible && !status.mini,
					onClick = status.onToggle,
					label = { Text(stringResource(R.string.stream_status_toggle).uppercase()) },
					modifier = toolMod) }
                "mini" -> { if(status != null)
				FilterChip(
					selected = status.visible && status.mini,
					onClick = status.onMini,
					label = { Text(stringResource(R.string.stream_status_mini).uppercase()) },
					modifier = toolMod) }
                "mapping" -> { if(mapping != null)
				FilterChip(
					selected = mapping.visible,
					onClick = mapping.onOpen,
					label = { Text(stringResource(R.string.stream_mapping_toggle).uppercase()) },
					modifier = toolMod) }
                "lightbar" -> { if(lightbar != null)
				FilterChip(
					selected = lightbar.visible,
					onClick = lightbar.onOpen,
					label = { Text(stringResource(R.string.stream_lightbar_toggle).uppercase()) },
					modifier = toolMod) }
                "pip" -> { if(pip != null)
				FilterChip(
					selected = false,
					onClick = pip.onEnter,
					label = { Text(stringResource(R.string.stream_pip_toggle).uppercase()) },
					modifier = toolMod) }
                "autotune" -> { if(options.onAutoTune != null)
				FilterChip(
					selected = options.autoTuneStatus.isNotBlank(),
					onClick = options.onAutoTune,
					label = { Text("AUTO-TUNE") },
					modifier = toolMod) }
                else -> Unit
            }
        } }
    }
    var reorderTools by remember { mutableStateOf(false) }
    FilterChip(selected = reorderTools, onClick = { reorderTools = !reorderTools },
        label = { Text("REORDER") }, modifier = Modifier.heightIn(min = 48.dp).dpadTarget())
    if(reorderTools) {
        Text("Move overlay buttons with Left / Right", style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        order.forEach { id ->
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(id.uppercase(), modifier = Modifier.weight(1f))
                TextButton(onClick = {
                    order = com.hdrdualcontroller.app.stream.StreamToolReorder.move(order, id, -1)
                    prefs.edit().putString("order", order.joinToString(",")).apply()
                }, modifier = Modifier.dpadTarget()) { Text("Left") }
                TextButton(onClick = {
                    order = com.hdrdualcontroller.app.stream.StreamToolReorder.move(order, id, 1)
                    prefs.edit().putString("order", order.joinToString(",")).apply()
                }, modifier = Modifier.dpadTarget()) { Text("Right") }
            }
        }
    }
    if(options.autoTuneStatus.isNotBlank()) {
        Text(options.autoTuneStatus, style = MaterialTheme.typography.bodySmall)
        if(options.onApplyAutoTune != null)
            TextButton(onClick = options.onApplyAutoTune, modifier = Modifier.dpadTarget()) { Text("Apply for next session") }
    }
    if (order != defaults) {
        androidx.compose.material3.TextButton(onClick = {
            order = defaults
            prefs.edit().remove("order").apply()
        }, modifier = Modifier.dpadTarget()) { Text("Reset button order") }
    }
        if(status != null && status.visible) {
        Text(if(status.mini) "Mini overlay position" else "Status overlay size and position",
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp))
        if(!status.mini) {
            FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0, 1, 2).forEach { size ->
                    FilterChip(selected = status.size == size, onClick = { status.onSetSize(size) },
                        label = { Text(com.hdrdualcontroller.app.stream.OverlayLayoutPolicy.sizeLabel(size)) },
                        modifier = Modifier.heightIn(min = 48.dp).dpadTarget())
                }
            }
        }
        FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if(status.mini) {
                listOf(0, 3).forEach { corner ->
                    FilterChip(
                        selected = com.hdrdualcontroller.app.stream.OverlayLayoutPolicy.miniAtTop(status.corner) == (corner == 0),
                        onClick = { status.onSetCorner(corner) },
                        label = { Text(com.hdrdualcontroller.app.stream.OverlayLayoutPolicy.miniBandLabel(corner)) },
                        modifier = Modifier.heightIn(min = 48.dp).dpadTarget())
                }
            } else {
                listOf(0, 1, 2, 3).forEach { corner ->
                    FilterChip(selected = status.corner == corner, onClick = { status.onSetCorner(corner) },
                        label = { Text(com.hdrdualcontroller.app.stream.OverlayLayoutPolicy.cornerLabel(corner)) },
                        modifier = Modifier.heightIn(min = 48.dp).dpadTarget())
                }
            }
        }
    }
    if (showBreak) SwitchRow("Hourly reminder · Take a 10-minute break", enabled) {
        enabled = it
        prefs.edit().putBoolean("breaks", it).apply()
    }

	AudioControls(options)

	if(options.pocketBlackoutAvailable) {
		SwitchRow(stringResource(R.string.stream_xr_pocket_blackout), options.pocketBlackout, onChange = options.onPocketBlackout)
	}

}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PictureControls(options: StreamOptions)
{
	Text(
		stringResource(R.string.stream_display_mode),
		style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
		modifier = Modifier.padding(top = 8.dp))
	FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp))
	{
		DisplayModeChip(TransformMode.FIT, R.string.stream_display_fit, options)
		DisplayModeChip(TransformMode.ZOOM, R.string.stream_display_zoom, options)
		DisplayModeChip(TransformMode.STRETCH, R.string.stream_display_stretch, options)
	}
	SwitchRow("XR glasses mode", options.xrEnabled, onChange = options.onXrMode)
	if(options.xrEnabled) Text(options.xrOutputStatus + " · Fit presentation", style = MaterialTheme.typography.bodySmall)

	Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically)
	{
		Text(
			stringResource(R.string.stream_controls_opacity),
			style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.weight(1f))
		Text("${options.controlsOpacityPercent}%", style = MaterialTheme.typography.labelLarge)
	}
	Slider(
		value = options.controlsOpacityPercent.toFloat(),
		onValueChange = { options.onControlsOpacity(it.toInt()) },
		valueRange = 20f..100f,
		modifier = Modifier.dpadTarget().tvNudge(
			onLeft = { options.onControlsOpacity((options.controlsOpacityPercent - 5).coerceAtLeast(20)) },
			onRight = { options.onControlsOpacity((options.controlsOpacityPercent + 5).coerceAtMost(100)) }))
}

@Composable
private fun AudioControls(options: StreamOptions)
{
	SwitchRow(stringResource(R.string.stream_microphone), options.microphone, onChange = options.onMicrophone)

	Text(stringResource(R.string.first_sin_gameplay_volume) + " ${options.gameplayVolumePercent}%",
		style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
	Slider(
		value = options.gameplayVolumePercent.toFloat(),
		onValueChange = { options.onGameplayVolume(it.toInt()) },
		valueRange = 0f..100f,
		modifier = Modifier.dpadTarget().tvNudge(
			onLeft = { options.onGameplayVolume((options.gameplayVolumePercent - 5).coerceAtLeast(0)) },
			onRight = { options.onGameplayVolume((options.gameplayVolumePercent + 5).coerceAtMost(100)) }))
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit)
{
	Row(
		Modifier
			.fillMaxWidth()
			.heightIn(min = 48.dp)
			.dpadTarget()
			.tvActivate(enabled = enabled) { onChange(!checked) }.alpha(if(enabled) 1f else 0.5f),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
		Switch(checked = checked, onCheckedChange = null, enabled = enabled)
	}
}

@Composable
private fun DisplayModeChip(mode: TransformMode, label: Int, options: StreamOptions)
{
	FilterChip(
		selected = options.displayMode == mode,
		onClick = { options.onDisplayMode(mode) },
		label = { Text(stringResource(label)) },
		modifier = Modifier.heightIn(min = 48.dp).tvConfirm { options.onDisplayMode(mode) }.dpadTarget())
}

@Composable
private fun ErrorDialog(kind: StreamErrorKind, detail: String, onReconnect: (() -> Unit)?, onQuit: () -> Unit)
{
	AlertDialog(
		onDismissRequest = onQuit,
		title = { Text(stringResource(kind.title)) },
		text = {
			Column {
				Text(stringResource(kind.body))
				Text(
					detail,
					style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.padding(top = 12.dp))
			}
		},
		confirmButton = {
			if(onReconnect != null)
				Button(
					onClick = onReconnect,
					colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF1B4F9C), contentColor = Color.White),
					modifier = Modifier.heightIn(min = 48.dp).dpadTarget()) { Text("Reconnect", color = Color.White) }
			else
				Button(onClick = onQuit, modifier = Modifier.heightIn(min = 48.dp).dpadTarget()) { Text("Close", color = Color.White) }
		},
		dismissButton = {
			if(onReconnect != null)
				OutlinedButton(
					onClick = onQuit,
					colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF102033)),
					modifier = Modifier.heightIn(min = 48.dp).border(2.dp, Color(0xFF1B4F9C), RoundedCornerShape(20.dp)).dpadTarget()) {
					Text("Close", color = Color(0xFF102033))
				}
		})
}

@Composable
private fun PinDialog(incorrect: Boolean, onSubmit: (String) -> Unit, onQuit: () -> Unit)
{
	var entry by remember { mutableStateOf(LoginPinEntry()) }
	val pin = entry.digits
	val submitted = entry.submitted
	val dialogFocus = remember { FocusRequester() }
	fun setPin(value: String) {
		val (next, complete) = entry.update(value)
		entry = next
		if(complete != null) onSubmit(complete)
	}
	fun append(digit: Char) { setPin(entry.digits + digit) }
	fun erase() { setPin(entry.digits.dropLast(1)) }
	AlertDialog(
		onDismissRequest = onQuit,
		modifier = Modifier.focusRequester(dialogFocus).onPreviewKeyEvent { event ->
			val key = event.nativeKeyEvent
			if (!ControllerPinInput.isController(key.source, key.device?.sources ?: 0)) {
				false
			} else {
				val digit = ControllerPinInput.digit(key.keyCode)
				val handled = digit != null || key.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT ||
					key.keyCode == KeyEvent.KEYCODE_BUTTON_START
				if (handled && key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) {
					when {
						digit != null -> append(digit)
						key.keyCode == KeyEvent.KEYCODE_BUTTON_SELECT -> erase()
					}
				}
				handled
			}
		}.focusable(),
		title = { Text(stringResource(R.string.alert_message_login_pin_request)) },
		text = {
			LaunchedEffect(Unit) { runCatching { dialogFocus.requestFocus() } }
			Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
				OutlinedTextField(
					value = TextFieldValue(pin, selection = TextRange(pin.length)),
					onValueChange = { setPin(it.text) },
					enabled = !submitted,
					textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr),
					modifier = Modifier.fillMaxWidth(),
					singleLine = true,
					isError = incorrect,
					supportingText = if(incorrect) ({ Text(stringResource(R.string.stream_pin_incorrect)) }) else null,
					visualTransformation = PasswordVisualTransformation(),
					keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
				Text(stringResource(R.string.first_sin_pin_controller_hint), style = MaterialTheme.typography.bodySmall)
				ControllerPinInput.keys.chunked(5).forEach { keys ->
					Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
						keys.forEach { key ->
							OutlinedButton(
								onClick = { append(key.digit) },
								enabled = !submitted && pin.length < 4,
								modifier = Modifier.weight(1f).heightIn(min = 48.dp).dpadTarget(RoundedCornerShape(12.dp)),
								shape = RoundedCornerShape(12.dp),
								contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp)
							) {
								Column(horizontalAlignment = Alignment.CenterHorizontally) {
									Box(Modifier.size(30.dp).background(Color.White, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
										Text(key.label, color = Color(0xFF191522), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
									}
									Text(key.digit.toString(), style = MaterialTheme.typography.titleMedium)
								}
							}
						}
					}
				}
				TextButton(onClick = { erase() }, enabled = !submitted && pin.isNotEmpty(), modifier = Modifier.dpadTarget()) {
					Text(stringResource(R.string.first_sin_pin_erase))
				}
			}
		},
		confirmButton = {
			if(submitted) Text(stringResource(R.string.first_sin_pin_submitting), modifier = Modifier.padding(8.dp))
		},
		dismissButton = {
			TextButton(onClick = onQuit, modifier = Modifier.heightIn(min = 48.dp).dpadTarget()) { Text(stringResource(R.string.action_quit_session)) }
		})
}

/**
 * NIXANI: status overlay. Everything the "Stream status" panel shows, already formatted by the activity.
 * [size]: 0 small (only [compactLines]), 1 medium, 2 large. [corner]: 0 top-left, 1 top-right, 2 bottom-right, 3 bottom-left.
 */
class StreamStatusInfo(
	val visible: Boolean,
	val lines: List<String>,
	val compactLines: List<String>,
	val miniLines: List<String> = emptyList(),
	val miniBar: String = "",
	val mini: Boolean = false,
	val size: Int,
	val corner: Int,
	val onToggle: () -> Unit,
	val onMini: () -> Unit = {},
	val onCycleSize: () -> Unit,
	val onMoveCorner: () -> Unit,
    val ratings: Map<String, MetricHealth> = emptyMap(),
	val onSetSize: (Int) -> Unit = {},
	val onSetCorner: (Int) -> Unit = {},
)

/**
 * NIXANI: translucent "Stream status" panel, ported from the Senshi stream screen. Tap on the box cycles Small / Medium /
 * Large (text, padding and width scale; compact keeps its summary, medium and large retain the complete stats); long-press moves it to the next
 * corner. It is the only part that handles pointer input.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StreamStatusPanel(lines: List<String>, size: Int, geometry: OverlayLayoutPolicy.StatusGeometry, ratings: Map<String, MetricHealth>, controllerStatus: DualSenseCardMonitor.State, onTap: () -> Unit, onLongPress: () -> Unit, lowGlare: Boolean = false, modifier: Modifier = Modifier)
{
	val textSize = when(size) { 0 -> 11.sp; 2 -> 17.sp; else -> 13.sp }
	val titleSize = when(size) { 2 -> 19.sp; else -> 14.sp }
	val lineHeight = when(size) { 0 -> 13.sp; 2 -> 20.sp; else -> 16.sp }
	val wideStatus = geometry.twoColumns
	val shape = RoundedCornerShape(if(size == 0) 8.dp else 12.dp)
	val hint = stringResource(R.string.first_sin_status_scroll_hint)
	val scroll = rememberScrollState()
	val heightLimit = (LocalConfiguration.current.screenHeightDp * when(size) { 0 -> 0.30f; 2 -> 0.75f; else -> 0.55f }).dp
	Column(
		modifier
			.background(if(lowGlare) Color(0x66000000) else com.hdrdualcontroller.app.ui.theme.LocalAppearancePalette.current.overlay.toComposeColor(), shape)
			.border(1.dp, if(lowGlare) Color(0x33FFFFFF) else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), shape)
			.combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClick = onTap, onLongClick = onLongPress)
			.then(Modifier.focusPropertiesOff())
			.semantics { contentDescription = hint }
			.widthIn(max = geometry.widthDp.dp)
			.heightIn(max = heightLimit)
			.padding(horizontal = geometry.horizontalPaddingDp.dp, vertical = geometry.verticalPaddingDp.dp)
			.verticalScroll(scroll)
	) {
		if(size != 0)
		{
			Text(stringResource(R.string.stream_status_title), color = LocalAppearancePalette.current.onOverlay.toComposeColor(), fontWeight = FontWeight.Bold, fontSize = titleSize, lineHeight = if(size == 2) 22.sp else 16.sp)
			Text(hint, color = Color.LightGray, fontSize = 10.sp, lineHeight = 12.sp)
			Spacer(Modifier.height(if(size == 2) 5.dp else 3.dp))
		}
		val renderLines: @Composable (List<String>) -> Unit = { values ->
        for(line in values) {
            val rating = ratings[line]
            Text(if(rating == null) line else line + " · " + rating.label(), color = rating?.color() ?: LocalAppearancePalette.current.onOverlay.toComposeColor(), fontSize = textSize, lineHeight = lineHeight)
        }
        }
        val controllerMetrics: @Composable () -> Unit = {
        var timing by remember { mutableStateOf(com.hdrdualcontroller.app.dualsense.liveControllerTiming.snapshot(android.os.SystemClock.uptimeMillis() * 1_000_000L)) }
        var submissionRate by remember { mutableStateOf(com.hdrdualcontroller.app.dualsense.ControllerSubmissionRate.perSecond(android.os.SystemClock.uptimeMillis())) }
        var dispatchLatency by remember { mutableStateOf(com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.averageMs()) }
        LaunchedEffect(Unit) {
            while(true) {
                submissionRate = com.hdrdualcontroller.app.dualsense.ControllerSubmissionRate.perSecond(android.os.SystemClock.uptimeMillis())
                dispatchLatency = com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.averageMs()
                timing = com.hdrdualcontroller.app.dualsense.liveControllerTiming.snapshot(android.os.SystemClock.uptimeMillis() * 1_000_000L)
                kotlinx.coroutines.delay(1000)
            }
        }
        Text(String.format(java.util.Locale.US, "Pad submissions: %.1f/s", submissionRate), color = Color.White, fontSize = textSize, lineHeight = lineHeight)
        val dispatchRating = MetricHealth.lower(dispatchLatency?.takeIf { controllerStatus.connected }, 2.0, 5.0)
        Text("Pad dispatch to JNI: " + (dispatchLatency?.takeIf { controllerStatus.connected }?.let { String.format(java.util.Locale.US, "%.3f ms", it) } ?: "Unavailable") + " · " + dispatchRating.label(), color = dispatchRating.color(), fontSize = textSize, lineHeight = lineHeight)
        val rate = timing.rateHz
        val jitter = timing.jitterMs
        if(controllerStatus.connected && rate != null && jitter != null) {
            val sticksMoving = com.hdrdualcontroller.app.dualsense.ControllerStickMotion.activeRecently()
            val rateRating = MetricHealth.controllerRate(timing.activeRateHz, timing.samples, controllerStatus.transport, controllerStatus.edge, sticksMoving)
            val jitterRating = if(sticksMoving) MetricHealth.jitter(jitter, rate, timing.samples) else MetricHealth.UNKNOWN
            Text(if(!sticksMoving) "Move the sticks to measure" else String.format(java.util.Locale.US, "Pad samples: %.0f Hz", timing.activeRateHz ?: rate) + " · " + rateRating.label(), color = rateRating.color(), fontSize = textSize, lineHeight = lineHeight)
            Text(String.format(java.util.Locale.US, "Pad jitter: %.2f ms", jitter) + " · " + jitterRating.label(), color = jitterRating.color(), fontSize = textSize, lineHeight = lineHeight)
            run {
                val gap = timing.maxIntervalMs
                if(gap != null) {
                    val health = com.hdrdualcontroller.app.dualsense.ControllerTimingHealth.label(
                        controllerStatus.connected, timing, android.os.SystemClock.uptimeMillis() * 1_000_000L, timing.lastSampleNs)
                    Text(String.format(java.util.Locale.US, "Pad max gap: %.2f ms · %s", gap, health), color = MetricHealth.gap(gap, rate, timing.samples).color(), fontSize = textSize, lineHeight = lineHeight)
                }
            }
        } else {
            Text("Pad samples / jitter: Unavailable", color = MetricHealth.UNKNOWN.color(), fontSize = textSize, lineHeight = lineHeight)
        }
        Text("Pad samples in window: " + timing.samples, color = Color.White, fontSize = textSize, lineHeight = lineHeight)
        }
        if(wideStatus) {
            val split = OverlayLayoutPolicy.detailedColumnSplit(lines.size)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(geometry.columnGutterDp.dp)) {
                Column(Modifier.weight(1f)) { renderLines(lines.take(split)) }
                Column(Modifier.weight(1f)) { renderLines(lines.drop(split)); controllerMetrics() }
            }
        } else {
            renderLines(lines)
            if(size != 0) controllerMetrics()
        }
        if(size == 0) Text(hint, color = Color.LightGray, fontSize = 10.sp, lineHeight = 12.sp)
	}
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
private fun CategorizedMini(status: StreamStatusInfo, modifier: Modifier) {
    FlowRow(modifier.background(Color(0xB8000000), RoundedCornerShape(12.dp))
        .combinedClickable(onClick = status.onToggle, onLongClick = status.onMoveCorner)
        .focusPropertiesOff().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf("Video" to status.miniLines.take(2), "Network" to status.miniLines.drop(2).take(2),
            "Device" to status.miniLines.drop(4)).forEach { (label, values) ->
            Column {
                Text(label, color = Color(0xFF73DFFF), style = MaterialTheme.typography.labelSmall)
                values.forEach { Text(it, color = Color.White, fontSize = 12.sp) }
            }
        }
    }
}

/** Classic single-row MINI telemetry strip. Never collapses into a vertical box. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StreamMiniBar(text: String, onTap: () -> Unit, onLongPress: () -> Unit, lowGlare: Boolean = false, modifier: Modifier = Modifier)
{
	val shape = RoundedCornerShape(50)
	val scroll = androidx.compose.foundation.rememberScrollState()
	Row(
		modifier
			.background(if(lowGlare) Color(0x4D000000) else com.hdrdualcontroller.app.ui.theme.LocalAppearancePalette.current.overlay.toComposeColor(), shape)
			.border(1.dp, if(lowGlare) Color(0x28FFFFFF) else MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), shape)
			.combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
				onClick = onTap, onLongClick = onLongPress)
			.then(Modifier.focusPropertiesOff())
			.padding(horizontal = 6.dp, vertical = if(rememberTelevision()) 1.dp else 3.dp)
			.horizontalScroll(scroll),
		verticalAlignment = Alignment.CenterVertically
	) {
		Text(
			text.ifBlank { "Waiting for live stream stats" },
			color = if(lowGlare) Color(0xCCFFFFFF) else com.hdrdualcontroller.app.ui.theme.LocalAppearancePalette.current.onOverlay.toComposeColor(),
			fontSize = if(rememberTelevision()) 13.sp else 10.sp,
			fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
			maxLines = 1,
			softWrap = false,
			overflow = androidx.compose.ui.text.style.TextOverflow.Visible)
	}
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun XrPocketVeil(onWake: () -> Unit)
{
	Box(
		Modifier
			.fillMaxSize()
			.background(Color.Black)
			.combinedClickable(
				interactionSource = remember { MutableInteractionSource() },
				indication = null,
				onClick = {},
				onDoubleClick = onWake)
			.focusPropertiesOff(),
		contentAlignment = Alignment.Center)
	{
		Text(
			stringResource(R.string.stream_xr_pocket_wake),
			color = Color.White.copy(alpha = 0.55f),
			textAlign = TextAlign.Center,
			modifier = Modifier.padding(32.dp))
	}
}

private fun Modifier.focusPropertiesOff(): Modifier =
	this.focusProperties { canFocus = false }

private fun Modifier.tvNudge(onLeft: () -> Unit, onRight: () -> Unit): Modifier =
	this.onPreviewKeyEvent { event ->
		val key = event.nativeKeyEvent
		if(key.action != KeyEvent.ACTION_DOWN) return@onPreviewKeyEvent false
		when(key.keyCode) {
			KeyEvent.KEYCODE_DPAD_LEFT -> { onLeft(); true }
			KeyEvent.KEYCODE_DPAD_RIGHT -> { onRight(); true }
			else -> false
		}
	}

/** NIXANI v34: picture-in-picture button of the options panel. */
class StreamPipInfo(val onEnter: () -> Unit)

/** NIXANI v37: the stream is auto-paused (phone call / controller disconnected). [reasonRes] and [hintRes] are string resources. */
class StreamAutoPauseInfo(val reasonRes: Int, val hintRes: Int, val onResume: () -> Unit)

/** Covers the stream, absorbs touches, says why it is paused and offers Resume. */
@Composable
private fun AutoPauseScreen(info: StreamAutoPauseInfo)
{
	Box(
		Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.82f))
			.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
		contentAlignment = Alignment.Center)
	{
		Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp))
		{
			Text(stringResource(R.string.auto_pause_title), color = Color.White, fontSize = 32.sp, fontWeight = FontWeight.Bold)
			Text(stringResource(info.reasonRes), color = Color.White, fontSize = 20.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
			Text(stringResource(info.hintRes), color = Color.White.copy(alpha = 0.8f), textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
			Button(onClick = info.onResume, modifier = Modifier.padding(top = 24.dp).dpadTarget()) { Text(stringResource(R.string.auto_pause_resume)) }
		}
	}
}

/** NIXANI v29: the in-stream button mapping. [live] gives the physical controller's current state, [onChanged] reports saved changes. */
class StreamMappingInfo(
	val visible: Boolean,
	val onOpen: () -> Unit,
	val onClose: () -> Unit,
	/** The sheet entered / left the screen, however that happened (Done, back, tap outside, state change): game input is off in between. */
	val onShown: () -> Unit,
	val onHidden: () -> Unit,
	val live: () -> LiveSnapshot,
	val onChanged: (ControllerLayout, ControllerProfile, String) -> Unit,
)

/**
 * NIXANI v29: full-height sheet with the same content as Settings > Button mapping (layout chips, groups, dropdowns, stick options, live
 * highlights). It is scrollable, wide in landscape, absorbs its own touches so nothing reaches the on-screen controls underneath, and
 * closes with Done or Back. Changes are saved and applied at once.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun MappingSheet(mapping: StreamMappingInfo)
{
	BackHandler(onBack = mapping.onClose)
	DisposableEffect(Unit) {
		mapping.onShown()
		onDispose { mapping.onHidden() }
	}
	val context = LocalContext.current
	val prefs = remember { Preferences(context) }
	val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
	val isTv = rememberTelevision()
	val firstRowFocus = remember { FocusRequester() }
	val doneFocus = remember { FocusRequester() }
	LaunchedEffect(isTv) {
		kotlinx.coroutines.delay(80)
		runCatching { firstRowFocus.requestFocus() }
	}
	Box(
		Modifier
			.fillMaxSize()
			.background(Color(0x33000000))
			.focusProperties { canFocus = false }
			.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = mapping.onClose))
	val panelLeft = prefs.streamPanelOnLeft
	Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
		contentAlignment = if(panelLeft) Alignment.CenterStart else Alignment.CenterEnd)
	{
		Surface(
			modifier = Modifier
				.fillMaxWidth(if(isTv || landscape) 0.62f else 1f)
				.fillMaxHeight(if(isTv || landscape) 1f else 0.78f)
				.padding(8.dp)
				.focusProperties { exit = { FocusRequester.Cancel } }
				.focusGroup()
				.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
			shape = RoundedCornerShape(24.dp),
			color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.82f),
			contentColor = MaterialTheme.colorScheme.onSurface,
			tonalElevation = 6.dp
		) {
			Column(Modifier.fillMaxSize())
			{
				Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically)
				{
					Text("Controller mapping", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
					TextButton(onClick = mapping.onClose, modifier = Modifier.heightIn(min = 48.dp).focusRequester(doneFocus).dpadTarget()) { Text(stringResource(R.string.action_done)) }
				}
				Column(Modifier.weight(1f).verticalScroll(rememberScrollState()))
				{
					ControllerMappingContent(prefs, live = mapping.live, onChanged = mapping.onChanged, streamSheet = true, firstRowFocus = firstRowFocus, doneFocus = doneFocus)
				}
			}
		}
	}
}

/** NIXANI lightbar: the in-stream lightbar sheet. */
class StreamLightbarInfo(
	val visible: Boolean,
	val onOpen: () -> Unit,
	val onClose: () -> Unit,
	val onShown: () -> Unit,
	val onHidden: () -> Unit,
)

@Composable
private fun LightbarSwatch(rgb: Int, size: androidx.compose.ui.unit.Dp)
{
	Box(Modifier.size(size).background(Color(0xFF000000.toInt() or rgb), RoundedCornerShape(6.dp)).border(1.dp, Color.Gray, RoundedCornerShape(6.dp)))
}

/**
 * NIXANI lightbar: shows the current lightbar colour (swatch + hex), the game colour, a "Use game colour" switch, 9 presets and
 * hue / brightness sliders. Applies live. Blocks game input while open, like the mapping sheet (onShown / onHidden).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LightbarPanelBody()
{
	val state by com.hdrdualcontroller.app.dualsense.LightbarController.state.collectAsState()
	Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			LightbarSwatch(state.shown, 28.dp)
			Text("Current color")
		}
		SwitchRow(stringResource(R.string.stream_lightbar_use_game), state.override == null && !state.randomEnabled) { on ->
			if(on) com.hdrdualcontroller.app.dualsense.LightbarController.useGameColor()
			else com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(state.shown)
		}
		SwitchRow(stringResource(R.string.first_sin_rgb_random), state.randomEnabled, enabled = state.sessionActive) {
			com.hdrdualcontroller.app.dualsense.LightbarController.setRandomEnabled(it)
		}
		if(state.randomEnabled) {
			Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				for(seconds in com.hdrdualcontroller.app.dualsense.LightbarLogic.RANDOM_INTERVALS) {
					FilterChip(selected = state.randomInterval == seconds,
						onClick = { com.hdrdualcontroller.app.dualsense.LightbarController.setRandomInterval(seconds) },
						label = { Text("${seconds}s") }, modifier = Modifier.dpadTarget())
				}
			}
			SwitchRow(stringResource(R.string.first_sin_rgb_smooth), state.randomSmooth) {
				com.hdrdualcontroller.app.dualsense.LightbarController.setRandomSmooth(it)
			}
            Text(stringResource(R.string.stream_lightbar_brightness) + ": " + (state.randomBrightness * 100).toInt() + "%")
            Slider(value = state.randomBrightness, onValueChange = { com.hdrdualcontroller.app.dualsense.LightbarController.setRandomBrightness(it) },
                modifier = Modifier.dpadTarget().tvNudge(
                    onLeft = { com.hdrdualcontroller.app.dualsense.LightbarController.setRandomBrightness((state.randomBrightness - 0.05f).coerceIn(0.05f, 1f)) },
                    onRight = { com.hdrdualcontroller.app.dualsense.LightbarController.setRandomBrightness((state.randomBrightness + 0.05f).coerceIn(0.05f, 1f)) }))
		}
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for((index, rgb) in com.hdrdualcontroller.app.dualsense.LightbarLogic.PRESETS.withIndex()) {
                Box(Modifier.size(42.dp).background(Color(0xFF000000.toInt() or rgb), RoundedCornerShape(10.dp))
                    .semantics { contentDescription = "Color preset ${index + 1}" }
                    .dpadTarget(RoundedCornerShape(10.dp))
                    .tvActivate(enabled = !state.randomEnabled) { com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(rgb) })
            }
        }
	}
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun LightbarSheet(info: StreamLightbarInfo)
{
	BackHandler(onBack = info.onClose)
	DisposableEffect(Unit) {
		info.onShown()
		onDispose { info.onHidden() }
	}
	val state by com.hdrdualcontroller.app.dualsense.LightbarController.state.collectAsState()
	val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
	val startHsv = com.hdrdualcontroller.app.dualsense.LightbarLogic.rgbToHsv(state.override ?: state.shown)
	var hue by remember { mutableStateOf(startHsv.first) }
	var brightness by remember { mutableStateOf(if(startHsv.third < 0.05f) 1f else startHsv.third) }
	var saturation by remember { mutableStateOf(if(startHsv.second < 0.05f) 1f else startHsv.second) }
	val isTv = rememberTelevision()
	val sheetFocus = remember { FocusRequester() }
	LaunchedEffect(isTv) {
		if(!isTv) return@LaunchedEffect
		kotlinx.coroutines.delay(50)
		runCatching { sheetFocus.requestFocus() }
	}
	Box(
		Modifier
			.fillMaxSize()
			.background(Color(0x33000000))
			.focusProperties { canFocus = false }
			.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = info.onClose))
	Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
		contentAlignment = if(Preferences(LocalContext.current).streamPanelOnLeft) Alignment.CenterStart else Alignment.CenterEnd)
	{
		Surface(
			modifier = Modifier
				.fillMaxWidth(if(isTv || landscape) 0.40f else 1f)
				.fillMaxHeight(if(isTv || landscape) 1f else 0.72f)
				.padding(8.dp)
				.focusProperties { exit = { FocusRequester.Cancel } }
				.focusGroup()
				.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
			shape = RoundedCornerShape(24.dp),
			color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.82f),
			contentColor = MaterialTheme.colorScheme.onSurface,
			tonalElevation = 6.dp
		) {
			Column(Modifier.fillMaxSize())
			{
				Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically)
				{
					Text("Lightbar", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.primary)
					TextButton(onClick = info.onClose, modifier = Modifier.heightIn(min = 48.dp).focusRequester(sheetFocus).dpadTarget()) { Text("Done") }
				}
				Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp))
				{
					Row(
						Modifier
							.fillMaxWidth()
							.tvActivate(enabled = !state.randomEnabled) {
								val rgb = state.override ?: state.shown
								val h = com.hdrdualcontroller.app.dualsense.LightbarLogic.rgbToHsv(rgb)
								hue = h.first
								saturation = if(h.second < 0.05f) 1f else h.second
								brightness = if(h.third < 0.05f) 1f else h.third
								com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(rgb)
							}
							.dpadTarget(RoundedCornerShape(12.dp))
							.padding(vertical = 4.dp),
						verticalAlignment = Alignment.CenterVertically,
						horizontalArrangement = Arrangement.spacedBy(12.dp)
					)
					{
						LightbarSwatch(state.shown, 40.dp)
						Column {
							Text("Current color", style = MaterialTheme.typography.bodyLarge)
							Text(
								if(state.randomEnabled) stringResource(R.string.first_sin_rgb_random) else if(state.override != null) stringResource(R.string.stream_lightbar_source_override) else stringResource(R.string.stream_lightbar_source_game),
								style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
							if(!state.randomEnabled)
								Text("Press OK to keep this colour and edit Hue / Brightness",
									style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
						}
					}
					Text(
						stringResource(R.string.stream_lightbar_game_color) + if(state.game != null) "" else ": " + stringResource(R.string.stream_lightbar_game_unknown),
						style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
					Text(
						stringResource(R.string.stream_lightbar_controller, if(state.controller == "edge") "DualSense Edge" else "DualSense"),
						style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SwitchRow(stringResource(R.string.stream_lightbar_use_game), state.override == null && !state.randomEnabled) { on ->
                        if(on) com.hdrdualcontroller.app.dualsense.LightbarController.useGameColor()
                        else com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(state.shown)
                    }
                    SwitchRow(stringResource(R.string.first_sin_rgb_random), state.randomEnabled, enabled = state.sessionActive) {
                        com.hdrdualcontroller.app.dualsense.LightbarController.setRandomEnabled(it)
                    }
                    if(state.randomEnabled) {
                        Text(stringResource(R.string.first_sin_rgb_interval), style = MaterialTheme.typography.labelLarge)
                        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for(seconds in com.hdrdualcontroller.app.dualsense.LightbarLogic.RANDOM_INTERVALS) {
                                FilterChip(selected = state.randomInterval == seconds,
                                    onClick = { com.hdrdualcontroller.app.dualsense.LightbarController.setRandomInterval(seconds) },
                                    label = { Text(stringResource(R.string.first_sin_rgb_seconds, seconds)) },
                                    modifier = Modifier.dpadTarget())
                            }
                        }
                        SwitchRow(stringResource(R.string.first_sin_rgb_smooth), state.randomSmooth) {
                            com.hdrdualcontroller.app.dualsense.LightbarController.setRandomSmooth(it)
                        }
                        Text(stringResource(R.string.stream_lightbar_brightness) + ": " + (state.randomBrightness * 100).toInt() + "%")
                        Slider(value = state.randomBrightness, onValueChange = { com.hdrdualcontroller.app.dualsense.LightbarController.setRandomBrightness(it) },
                            modifier = Modifier.dpadTarget().tvNudge(
								onLeft = { com.hdrdualcontroller.app.dualsense.LightbarController.setRandomBrightness((state.randomBrightness - 0.05f).coerceIn(0.05f, 1f)) },
								onRight = { com.hdrdualcontroller.app.dualsense.LightbarController.setRandomBrightness((state.randomBrightness + 0.05f).coerceIn(0.05f, 1f)) }))
                        Text(stringResource(R.string.first_sin_rgb_hint), style = MaterialTheme.typography.bodySmall)
                    }
					Text(stringResource(R.string.stream_lightbar_presets), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
					androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 6.dp))
					{
						for(p in com.hdrdualcontroller.app.dualsense.LightbarLogic.PRESETS)
							Box(
								Modifier
									.size(48.dp)
									.background(Color(0xFF000000.toInt() or p), RoundedCornerShape(10.dp))
									.border(if(!state.randomEnabled && state.override == p) 3.dp else 1.dp, if(!state.randomEnabled && state.override == p) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(10.dp))
									.tvActivate(enabled = !state.randomEnabled) {
										val h = com.hdrdualcontroller.app.dualsense.LightbarLogic.rgbToHsv(p)
										hue = h.first; saturation = if(h.second < 0.05f) 1f else h.second; brightness = h.third
										com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(p)
									}
									.dpadTarget(RoundedCornerShape(10.dp)))
					}
					Text(stringResource(R.string.stream_lightbar_hue) + ": " + hue.toInt() + "°", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
					Slider(value = hue, enabled = !state.randomEnabled, onValueChange = {
						hue = it
						com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(com.hdrdualcontroller.app.dualsense.LightbarLogic.hsvToRgb(hue, saturation, brightness))
					}, valueRange = 0f..360f, modifier = Modifier.dpadTarget().tvNudge(
						onLeft = {
							if(!state.randomEnabled) {
								hue = (hue - 8f).coerceIn(0f, 360f)
								com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(com.hdrdualcontroller.app.dualsense.LightbarLogic.hsvToRgb(hue, saturation, brightness))
							}
						},
						onRight = {
							if(!state.randomEnabled) {
								hue = (hue + 8f).coerceIn(0f, 360f)
								com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(com.hdrdualcontroller.app.dualsense.LightbarLogic.hsvToRgb(hue, saturation, brightness))
							}
						}))
					Text(stringResource(R.string.stream_lightbar_brightness) + ": " + (brightness * 100).toInt() + "%", style = MaterialTheme.typography.labelLarge)
					Slider(value = brightness, enabled = !state.randomEnabled, onValueChange = {
						brightness = it
						com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(com.hdrdualcontroller.app.dualsense.LightbarLogic.hsvToRgb(hue, saturation, brightness))
					}, valueRange = 0.05f..1f, modifier = Modifier.dpadTarget().tvNudge(
						onLeft = {
							if(!state.randomEnabled) {
								brightness = (brightness - 0.05f).coerceIn(0.05f, 1f)
								com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(com.hdrdualcontroller.app.dualsense.LightbarLogic.hsvToRgb(hue, saturation, brightness))
							}
						},
						onRight = {
							if(!state.randomEnabled) {
								brightness = (brightness + 0.05f).coerceIn(0.05f, 1f)
								com.hdrdualcontroller.app.dualsense.LightbarController.setOverride(com.hdrdualcontroller.app.dualsense.LightbarLogic.hsvToRgb(hue, saturation, brightness))
							}
						}))
					Spacer(Modifier.height(12.dp))
				}
			}
		}
	}
}


