// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import android.view.View
import android.media.AudioDeviceInfo
import android.media.AudioDeviceCallback
import com.hdrdualcontroller.app.lib.PsnHolepunch
import com.hdrdualcontroller.app.ui.stream.StreamAutoPauseInfo
import com.hdrdualcontroller.app.session.AutoPauseLogic
import android.view.InputDevice
import android.hardware.input.InputManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.os.Looper
import android.os.Handler
import android.os.PowerManager
import android.app.KeyguardManager
import android.media.AudioManager
import com.hdrdualcontroller.app.input.SystemInput
import androidx.activity.OnBackPressedCallback
import android.os.SystemClock
import android.hardware.display.DisplayManager
import android.app.ActivityManager
import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.util.Rational
import androidx.core.content.ContextCompat
import com.hdrdualcontroller.app.ui.stream.StreamPipInfo
import com.hdrdualcontroller.app.ui.stream.StreamLightbarInfo
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.*
import android.view.*
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.IntentCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.*
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.common.ext.viewModelFactory
import com.hdrdualcontroller.app.databinding.ActivityStreamBinding
import com.hdrdualcontroller.app.dualsense.DualSenseEdgeMonitor
import com.hdrdualcontroller.app.dualsense.DualSenseCardMonitor
import com.hdrdualcontroller.app.lib.Codec
import com.hdrdualcontroller.app.lib.ConnectInfo
import com.hdrdualcontroller.app.session.*
import com.hdrdualcontroller.app.touchcontrols.TouchControlsFragment
import com.hdrdualcontroller.app.touchcontrols.TouchpadOnlyFragment
import com.hdrdualcontroller.app.ui.stream.StreamOptions
import com.hdrdualcontroller.app.ui.stream.StreamQuickActions
import com.hdrdualcontroller.app.ui.stream.StreamOverlay
import com.hdrdualcontroller.app.ui.stream.StreamMappingInfo
import com.hdrdualcontroller.app.ui.stream.StreamStatusInfo
import com.hdrdualcontroller.app.ui.stream.StreamXrInfo
import com.hdrdualcontroller.app.ui.theme.DualPlayTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import androidx.lifecycle.lifecycleScope
import kotlin.math.min

class StreamActivity : AppCompatActivity()
{
	companion object
	{
		const val EXTRA_CONNECT_INFO = "connect_info"
		const val EXTRA_CONSOLE_NAME = "console_name"
		private const val HIDE_SYSTEM_UI_TIMEOUT_MS = 2000L
	private const val STATUS_REFRESH_MS = 1000L // NIXANI: status overlay
		private const val INPUT_DIAG_MS = 5000L // NIXANI v31: "DualSense: input" diagnostic line
		private const val PIP_ACTION_END = "com.hdrdualcontroller.app.action.PIP_END_SESSION"
	}

	private lateinit var viewModel: StreamViewModel
	private lateinit var binding: ActivityStreamBinding
	private lateinit var insetsController: WindowInsetsControllerCompat
	private fun applyAutoRotation()
	{
		if(isTvDevice) return
		requestedOrientation = if(Preferences(this).autoScreenRotation)
			android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
		else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
	}

	private val isTvDevice by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
		(resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION }

	private val uiVisibilityHandler = Handler(Looper.getMainLooper())

	// Estado del overlay en Compose.
	private var panelOpen by mutableStateOf(false)
    private var quickHapticsEnabled by mutableStateOf(true)
	private var sessionReport by mutableStateOf<com.hdrdualcontroller.app.stream.SessionReportStats?>(null)
	private var sessionReportLoading by mutableStateOf(false)
	private var sessionReportJob: Job? = null
	private fun reportActive() = sessionReportLoading || sessionReport != null
	private var sessionReachedConnected = false
	private var controllerRecoverStatus by mutableStateOf<String?>(null)
	private var controllerCardState by mutableStateOf(DualSenseCardMonitor.State())
	private var controllerRouteState by mutableStateOf("android")
	private var physicalMicPressed = false
    private var lastHardwareMicToggleMs = -1000L
	private var micEnabled by mutableStateOf(false)
	private var displayMode by mutableStateOf(TransformMode.FIT)
	private var controlsOpacity by mutableIntStateOf(100)
	private var systemBarsWereHidden = false
	private var xrGlassesOn by mutableStateOf(false)
	private var xrRefreshApplied = false
	private var xrFixedBuffer: Pair<Int, Int>? = null
	private var lastXrDisplaySignature: String? = null
	private var xrOutputStatus by mutableStateOf("Output refresh: unknown")
	private var xrScalePercent by mutableIntStateOf(100)
	private var xrPocketOption by mutableStateOf(false)
	private var xrPocketVeil by mutableStateOf(false)
	private var xrPocketWoken by mutableStateOf(false)
    private var lastWifiScanNoticeMs = 0L
    private var wifiScanRegistered = false
    private val wifiScanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if(intent?.action == android.net.wifi.WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                lastWifiScanNoticeMs = android.os.SystemClock.elapsedRealtime()
        }
    }
	private var headsetPlugReceiver: BroadcastReceiver? = null

	// NIXANI: status overlay ("Stream status" panel), remembered in preferences.
	private var statusOverlayOn by mutableStateOf(false)
	private var statusMini by mutableStateOf(false)
	private var statusLines by mutableStateOf<List<String>>(emptyList())
	private var statusMiniLines by mutableStateOf<List<String>>(emptyList())
	private var statusMiniBar by mutableStateOf("")
	private val metricWindow = MetricHealthWindow()
    private var statusRatings by mutableStateOf<Map<String, MetricHealth>>(emptyMap())
    private var statusCompactLines by mutableStateOf<List<String>>(emptyList())
	private var statusSize by mutableIntStateOf(1)
	private var statusCorner by mutableIntStateOf(OverlayLayoutPolicy.DEFAULT_STATUS_CORNER)
	private var statusPrevSample: StreamStatsSample? = null
    private var statusBitrateOrigin: StreamStatsSample? = null
    private var statusBitrateAverage: Double? = null
    private var lastBitrateComparisonMs = 0L
	private var statusRates: StreamRates? = null
	private var autoTuneStatus by mutableStateOf("")
	private var autoTuneSuggested by mutableStateOf<Int?>(null)
	private var autoTuneJob: kotlinx.coroutines.Job? = null

	private fun startAutoTune()
	{
		autoTuneJob?.cancel()
		autoTuneSuggested = null
		autoTuneStatus = "Measuring the live connection for 12 seconds…"
		autoTuneJob = lifecycleScope.launch {
			val samples = ArrayList<com.hdrdualcontroller.app.stream.AutoTune.Sample>()
			val started = android.os.SystemClock.elapsedRealtime()
			repeat(12) {
				kotlinx.coroutines.delay(1000)
				val rates = statusRates
				samples += com.hdrdualcontroller.app.stream.AutoTune.Sample(rates?.bitrateKbps, rates?.lossPercent?.takeIf { statusLossMeasured }, rates?.rttMs)
			}
			val away = viewModel.session.connectInfo.psnDuid != null
			val cap = if(away) viewModel.preferences.bitrateAwayCapKbps else
                minOf(viewModel.preferences.bitrateHomeCapKbps, BitrateAutoLogic.STANDARD_LOCAL_KBPS)
			val result = com.hdrdualcontroller.app.stream.AutoTune.suggest(samples, viewModel.session.connectInfo.videoProfile.bitrate, cap, android.os.SystemClock.elapsedRealtime() - started)
			autoTuneSuggested = result.suggestedKbps
			autoTuneStatus = result.message
		}
	}
    private var statusLossMeasured = false
	private var statusRaw: LongArray? = null // NIXANI v36: last native counters, for the performance stats
	private var statusSurfaceFps: Double? = null
	private var statusPerfLogged = false
	private val awayFreshness = AwayTelemetryFreshness()
    private val statusRefreshRunnable = object: Runnable {
		override fun run()
		{
			if(!statusOverlayOn && !viewModel.session.adaptiveAwayEnabled())
				return
			updateStatusLines()
			uiVisibilityHandler.postDelayed(this, STATUS_REFRESH_MS)
		}
	}

	override fun onCreate(savedInstanceState: Bundle?)
	{
		super.onCreate(savedInstanceState)
        wifiScanRegistered = runCatching {
            ContextCompat.registerReceiver(this, wifiScanReceiver,
                IntentFilter(android.net.wifi.WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            true
        }.getOrDefault(false)
        applyAutoRotation()

		val connectInfo = IntentCompat.getParcelableExtra(intent, EXTRA_CONNECT_INFO, ConnectInfo::class.java)
		if(connectInfo == null)
		{
			// A resume Intent without ConnectInfo must not drop a live session that still belongs
			// to the existing StreamActivity (singleTask + NEW_TASK can spawn an empty instance).
			if(StreamResumePolicy.releaseRetainedSessionOnEmptyLaunch(LiveStream.shouldReturnToStream()))
				LiveStream.release()
			finish()
			return
		}
		val consoleName = intent.getStringExtra(EXTRA_CONSOLE_NAME) ?: connectInfo.host

		viewModel = ViewModelProvider(this, viewModelFactory {
			StreamViewModel(application, connectInfo)
		})[StreamViewModel::class.java]

		viewModel.input.observe(this)
		viewModel.input.setGameInputSuppressed(false, "stream screen created") // never inherit a suppressed state

		binding = ActivityStreamBinding.inflate(layoutInflater)
		setContentView(binding.root)

		controlsOpacity = viewModel.preferences.touchControlsOpacity

		// NIXANI v34: background / PiP / keep awake
		quickHapticsEnabled = !viewModel.session.hapticsMuted
		StreamBackground.logSink = { viewModel.session.backgroundLog(it) }
		StreamBackground.endHandler = { reason -> runOnUiThread { endSession(reason) } }
		setSessionActive(true, "stream screen opened")
		LiveStream.retain(this)
		binding.surfaceView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
			if(!inPip) updatePipParams()
			applyXrSurfaceBuffer()
		}
		if(keepBackground() && Build.VERSION.SDK_INT >= 33 && !viewModel.preferences.notificationPermissionAsked &&
			checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
		{
			viewModel.preferences.notificationPermissionAsked = true
			notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
		}

		// DUALPLAY: sin COLOR_MODE_HDR la ventana se compone en SDR y el HDR10 sale lavado. Solo si el stream es HDR
		// The decoder gate allows HDR even if the display report is incomplete; actual output is logged.
		if(connectInfo.videoProfile.codec == Codec.CODEC_H265_HDR)
			window.colorMode = ActivityInfo.COLOR_MODE_HDR

		WindowCompat.setDecorFitsSystemWindows(window, false)
		insetsController = WindowCompat.getInsetsController(window, window.decorView)
		insetsController.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

		ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { _, insets ->
			// DUALPLAY: isVisible(systemBars()) exige que TODAS las barras estén visibles; con navegación por gestos la
			// barra inferior casi nunca lo está y el panel no salía al deslizar. Basta con que se vea alguna.
			val systemBars = insets.isVisible(WindowInsetsCompat.Type.statusBars()) || insets.isVisible(WindowInsetsCompat.Type.navigationBars())
			// Al arrancar las barras están visibles un instante: el panel solo se abre tras haberlas visto ocultas.
			if(!systemBars)
				systemBarsWereHidden = true
			else if(systemBarsWereHidden && !inPip && !pipFocusRecoveryPending &&
                viewModel.session.state.value === StreamStateConnected && autoPauseInfo == null && !panelOpen)
			{
				panelOpen = true
                syncOverlayInput("system bars opened options")
                updatePointerCapture("system bars opened options")
				uiVisibilityHandler.removeCallbacks(hideSystemUIRunnable)
				uiVisibilityHandler.postDelayed(hideSystemUIRunnable, HIDE_SYSTEM_UI_TIMEOUT_MS)
			}
			insets
		}

		com.hdrdualcontroller.app.lib.PsnHolepunch.setSwapStereo(
			getSharedPreferences("first_sin_audio", MODE_PRIVATE).getBoolean("swap_stereo", false))
		reloadXrPreferences()
		applyXrPresentation("stream screen created")
		updateMonitor()
		if(!xrGlassesOn && Preferences(this).lowLatency)
		{
			val choice = runCatching { LatencyDisplay.choose(this, connectInfo.videoProfile.maxFPS) }.getOrNull()
			if(choice != null)
			{
				viewModel.session.displayRefreshHint = choice.refresh
				applyHighRefresh(choice)
				logStatus("Latency: " + choice.description)
				// NIXANI v33: check what really took effect, and ask again if the panel is still slower
				for(delay in listOf(5000L, 10000L, 20000L))
					uiVisibilityHandler.postDelayed({ checkHighRefresh(choice, delay) }, delay)
			}
			else
				logStatus("Latency: display refresh unchanged (no mode with an exact multiple of " + connectInfo.videoProfile.maxFPS + " fps at the current size)")
		}
		else if(!xrGlassesOn)
			logStatus("Latency: Low latency mode is off")
		viewModel.input.onFnShortcut = { action -> handleFnShortcut(action) }
		applyXrSurfaceBuffer()
		viewModel.session.attachToSurfaceView(binding.surfaceView)

		// DUALPLAY: el touchpad del DualSense llega como puntero; con la captura no sale el cursor y entrega los dedos.
		binding.surfaceView.isFocusable = true
		binding.surfaceView.isFocusableInTouchMode = true
		binding.surfaceView.setOnCapturedPointerListener { _, event -> viewModel.input.onCapturedPointerEvent(event) }
		binding.surfaceView.addOnAttachStateChangeListener(object: View.OnAttachStateChangeListener {
			override fun onViewAttachedToWindow(v: View)
			{
				if(::viewModel.isInitialized)
				{
					StreamBackground.log("input: stream view attached to the window")
					scheduleCaptureRequest("view attached", true)
				}
			}
			override fun onViewDetachedFromWindow(v: View)
			{
				if(::viewModel.isInitialized)
					StreamBackground.log("input: stream view detached from the window")
			}
		})
		onBackPressedDispatcher.addCallback(this, backGuard)

		viewModel.session.state.observe(this, Observer {
			if(it === StreamStateConnected)
				sessionReachedConnected = true
			// A live session shows the report on every normal end, including a later Host is down quit.
			// Connect failures that never reached Connected keep the error dialog. A crash never gets here.
			if(it is StreamStateQuit && (sessionReachedConnected || !it.reason.isError))
				showSessionReport()
			onSessionStateChanged(it)
		})
		applyDisplayMode(TransformMode.values().firstOrNull { it.name == streamPrefs.getString("picture", null) } ?: TransformMode.FIT)
		applyXrPresentation("display mode applied")

		statusOverlayOn = Preferences(this).statusOverlayEnabled
		statusMini = Preferences(this).statusOverlayMini
		if(statusOverlayOn || viewModel.session.adaptiveAwayEnabled())
			uiVisibilityHandler.post(statusRefreshRunnable)
		statusSize = Preferences(this).statusOverlaySize
		statusCorner = Preferences(this).statusOverlayCorner
		viewModel.session.sessionStartedCallback = { uiVisibilityHandler.post { flushStatusLog() } }
		binding.composeOverlay.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
		binding.composeOverlay.setContent {
			DualPlayTheme {
				val state by viewModel.session.state.observeAsState(StreamStateIdle)
				val onScreenControls by viewModel.onScreenControlsEnabled.observeAsState(true)
				val touchpadOnly by viewModel.touchpadOnlyEnabled.observeAsState(false)
				if(sessionReportLoading) {
					com.hdrdualcontroller.app.ui.stream.SessionReportLoadingScreen(onClose = { finish() })
					return@DualPlayTheme
				}
				sessionReport?.let { report ->
					com.hdrdualcontroller.app.ui.stream.SessionReportScreen(
						stats = report,
						onOpenLog = { startActivity(android.content.Intent(this@StreamActivity, com.hdrdualcontroller.app.main.MainActivity::class.java).putExtra("open_logs", true)) },
						onShare = {
							if(isTvDevice) {
								startActivity(android.content.Intent(this@StreamActivity, com.hdrdualcontroller.app.main.MainActivity::class.java).putExtra("open_logs", true))
								Toast.makeText(this@StreamActivity, "Select Send Report to open the phone QR code", Toast.LENGTH_LONG).show()
							} else lifecycleScope.launch {
								runCatching {
									val files = withContext(Dispatchers.IO) {
										val logs = com.hdrdualcontroller.app.common.LogManager(this@StreamActivity).files.take(1)
										com.hdrdualcontroller.app.ui.settings.SessionReport.build(this@StreamActivity, logs)
									}
									com.hdrdualcontroller.app.ui.settings.SessionReport.share(this@StreamActivity, files, "Session Report")
								}.onFailure { Toast.makeText(this@StreamActivity, "Could not export session report", Toast.LENGTH_SHORT).show() }
							}
						},
						onClose = { finish() })
					return@DualPlayTheme
				}
				if(!inPip) StreamOverlay(
					consoleName = consoleName,
					state = state,
					panelOpen = panelOpen,
					onPanelOpenChange = {
                        panelOpen = it && state === StreamStateConnected && autoPauseInfo == null
						syncOverlayInput(if(panelOpen) "options panel opened" else "options panel closed")
						updatePointerCapture(if(panelOpen) "options panel opened" else "options panel closed")
						if(panelOpen) focusOptionsPanelForTv("options panel opened")
						else binding.surfaceView.post { binding.surfaceView.requestFocus() }
					},
					options = StreamOptions(
						onScreenControls = onScreenControls,
						touchpadOnly = touchpadOnly,
						microphone = micEnabled,
						displayMode = displayMode,
						controlsOpacityPercent = controlsOpacity,
						onOnScreenControls = {
							viewModel.setOnScreenControlsEnabled(it)
							if(it)
								viewModel.setTouchpadOnlyEnabled(false)
						},
						onTouchpadOnly = {
							viewModel.setTouchpadOnlyEnabled(it)
							if(it)
								viewModel.setOnScreenControlsEnabled(false)
						},
						onMicrophone = ::setMicrophone,
						onDisplayMode = ::applyDisplayMode,
						onControlsOpacity = {
							controlsOpacity = it
							viewModel.preferences.touchControlsOpacity = it
							applyControlsOpacity()
						},
						gameplayVolumePercent = viewModel.preferences.gameplayVolumePercent,
						onGameplayVolume = {
							viewModel.preferences.gameplayVolumePercent = it
							PsnHolepunch.setAudioVolume(it)
						},
						controllerRoute = controllerRouteState,
						onRecoverController = if(state is StreamStateConnected && autoPauseInfo == null) ::recoverControllerManually else null,
						controllerRecoverStatus = controllerRecoverStatus,
						xrEnabled = xrGlassesOn,
						xrOutputStatus = xrOutputStatus,
						onXrMode = ::setXrMode,
						pocketBlackoutAvailable = XrGlassesPolicy.pocketBlackoutAvailable(isTvDevice),
						pocketBlackout = xrPocketOption,
						onPocketBlackout = { enabled ->
							xrPocketOption = enabled
							viewModel.preferences.xrPocketBlackout = enabled
							xrPocketWoken = false
							applyXrPocketBlackout(if(enabled) "options toggle on" else "options toggle off")
						},
                        quick = StreamQuickActions(
                            ps5 = viewModel.session.connectInfo.ps5,
                            launchCodec = viewModel.session.connectInfo.videoProfile.codec.name,
                            launchBitrateKbps = viewModel.session.connectInfo.videoProfile.bitrate,
                            pacingLive = viewModel.session.livePacingAvailable,
                            hapticsEnabled = quickHapticsEnabled,
                            onPs = {
                                if(panelOpen && ownsGameplayWindow() && state === StreamStateConnected)
                                    viewModel.input.pulseMenuPs()
                            },
                            onHaptics = { enabled ->
                                quickHapticsEnabled = enabled
                                viewModel.session.setHapticsEnabled(enabled)
                                if(!enabled) (getSystemService(VIBRATOR_SERVICE) as? Vibrator)?.cancel()
                            },
                            onLatency = { profile ->
                                if(!viewModel.session.selectLatencyProfile(profile))
                                    Toast.makeText(this@StreamActivity, "Latency profile saved for next stream", Toast.LENGTH_SHORT).show()
                            },
                            onSleep = {
                                val queued = viewModel.session.requestConsoleSleep()
                                Toast.makeText(this@StreamActivity, if(queued) "Rest Mode request queued; waiting for console" else "Could not queue Rest Mode request", Toast.LENGTH_SHORT).show()
                            }),
						autoTuneStatus = autoTuneStatus,
						onAutoTune = { startAutoTune() },
						onApplyAutoTune = autoTuneSuggested?.let { suggested -> {
							val away = viewModel.session.connectInfo.psnDuid != null
							val cap = if(away) viewModel.preferences.bitrateAwayCapKbps else
                minOf(viewModel.preferences.bitrateHomeCapKbps, BitrateAutoLogic.STANDARD_LOCAL_KBPS)
							if(viewModel.preferences.bitrate == null) {
                                viewModel.preferences.autoTuneNextKbps = suggested.coerceAtMost(cap)
                                autoTuneStatus = "Saved ${suggested.coerceAtMost(cap)} kbps for the next session (subject to link limits). This stream keeps its starting bitrate."
                            } else {
                                viewModel.preferences.autoTuneNextKbps = 0
                                autoTuneStatus = "Manual bitrate is selected; Auto-tune was not saved. Manual request remains ${viewModel.preferences.bitrate} kbps."
                            }
							autoTuneSuggested = null
						} }),
					onReconnect = ::reconnect,
					onQuit = { finish() },
                    onEndSession = { endSession("stream options") },
					onSubmitPin = { viewModel.session.setLoginPin(it) },
					connectNote = viewModel.session.connectNote,
					status = StreamStatusInfo(
						visible = statusOverlayOn,
						lines = statusLines,
						compactLines = statusCompactLines,
						miniLines = statusMiniLines,
						miniBar = statusMiniBar,
						mini = statusMini,
                        ratings = statusRatings,
						size = statusSize,
						corner = statusCorner,
						onToggle = { applyOverlayMode(overlayMode().toggleStatus()) },
						onMini = { applyOverlayMode(overlayMode().toggleMini()) },
						onCycleSize = ::cycleStatusSize,
						onMoveCorner = ::moveStatusCorner,
						onSetSize = ::applyStatusSize,
						onSetCorner = ::applyStatusCorner),
					mapping = StreamMappingInfo(
						visible = mappingOpen,
						onOpen = { mappingOpen = true; panelOpen = true; syncOverlayInput("mapping opened"); focusOptionsPanelForTv("mapping opened") },
						onClose = { mappingOpen = false; syncOverlayInput("mapping closed"); focusOptionsPanelForTv("mapping closed") },
						onShown = ::onMappingShown,
						onHidden = ::onMappingHidden,
						live = { viewModel.input.liveSnapshot() },
						onChanged = { _, _, what -> viewModel.input.profileChanged(what) }),
					pip = if(pipAllowed()) StreamPipInfo(onEnter = { enterPip() }) else null,
					autoPause = autoPauseInfo,
					controllerStatus = controllerCardState,
					lightbar = StreamLightbarInfo(
						visible = lightbarOpen,
						onOpen = { lightbarOpen = true; panelOpen = true; syncOverlayInput("lightbar opened"); focusOptionsPanelForTv("lightbar opened") },
						onClose = { lightbarOpen = false; syncOverlayInput("lightbar closed"); focusOptionsPanelForTv("lightbar closed") },
						onShown = ::onLightbarShown,
						onHidden = ::onLightbarHidden),
					xr = StreamXrInfo(
						enabled = xrGlassesOn,
						insetHorizontalDp = XrGlassesPolicy.hudInsetsDp(xrGlassesOn).horizontalDp,
						insetVerticalDp = XrGlassesPolicy.hudInsetsDp(xrGlassesOn).verticalDp,
						lowGlare = XrGlassesPolicy.lowGlareOverlay(xrGlassesOn),
						pocketVeil = xrPocketVeil,
						onPocketWake = { wakeXrPocketBlackout("double-tap") }))
			}
		}

		if(Preferences(this).rumbleEnabled)
		{
			val vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
			viewModel.session.rumbleState.observe(this, Observer {
				if(viewModel.session.controllerHandlesRumble || viewModel.session.hapticsMuted)
					return@Observer
				val amplitude = min(255, (it.left.toInt() + it.right.toInt()) / 2)
				vibrator.cancel()
				if(amplitude == 0)
					return@Observer
				if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
					vibrator.vibrate(VibrationEffect.createOneShot(1000, amplitude))
				else
					vibrator.vibrate(1000)
			})
		}
	}

	private val controlsJobs = HashMap<String, Job>()
	private val touchLayers = HashMap<String, TouchControlsFragment>()
	private var mappingOpen by mutableStateOf(false) // NIXANI v29: button mapping sheet over the stream
	private var lightbarOpen by mutableStateOf(false) // NIXANI lightbar sheet
	private var reopenPanelAfterSheet = false
	private var lastNetworkLabel: String? = null
	private var lastResumeAtMs = 0L
	private var backgroundAudioMuted = false

	// ---- NIXANI v34: keep streaming in the background, picture-in-picture, keep awake (DeX), dim ----
	private val pipHomeToken = Any()
	private var inPip by mutableStateOf(false)
	@Volatile private var resumedNow = false
	@Volatile private var pipHid = false
	private var pipEntryPending = false
	private var pictureStale = false
    private var hasResumedStreamScreen = false
	private var tvBackArmedAt = 0L
	/** A call took the screen (this screen paused) while the stream keeps running in the background: the HID poller and the watchdog stay on. */
	@Volatile private var callHold = false
	private var pipReceiver: BroadcastReceiver? = null
	@Volatile private var pipFocusRecoveryPending = false
	private var pipFocusAttempts = 0
	private val pipFocusRetry = Runnable { restorePipFocus("scheduled retry") }
	private var endingSession = false
	private val streamPrefs by lazy { getSharedPreferences("streamTools", 0) }
    private val reminderHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var activeMinutes = 0
    private val reminderTick = object : Runnable {
        override fun run() {
            if (!sessionActive || endingSession || isDestroyed) return
            if (!streamPrefs.getBoolean(BreakReminderPolicy.PREF_ENABLED, false)) activeMinutes = 0
            else if (BreakReminderPolicy.shouldRemind(true, ++activeMinutes, streamPrefs.getInt(BreakReminderPolicy.PREF_INTERVAL, BreakReminderPolicy.DEFAULT_INTERVAL_MINUTES))) {
                activeMinutes = 0
                android.widget.Toast.makeText(applicationContext, BreakReminderPolicy.message(), android.widget.Toast.LENGTH_LONG).show()
            }
            reminderHandler.postDelayed(this, 60000L)
        }
    }
    private var sessionActive = false
	private var serviceStarted = false
	private var ownDimmed = false
	private var blackPending = false
	private var lastAwakeMethod = ""
	private val dimHandler = Handler(Looper.getMainLooper())
	private val redimRunnable = Runnable { if(ownDimmed) { applyOwnBrightness(true); StreamBackground.log("dim: on again") } }
	private val notificationPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
		StreamBackground.log("notification permission " + (if(granted) "granted" else "denied (the stream still runs in the background; the notification may be hidden)"))
	}

	private fun keepBackground() = viewModel.preferences.keepBackground
	private fun pipAllowed() = viewModel.preferences.pictureInPicture && viewModel.preferences.keepBackground &&
		packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
	private fun consoleLabel() = if(viewModel.connectInfo.ps5) "PS5" else "PS4"
	private fun isInteractive() = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive

	private fun displayId(): Int = runCatching { display?.displayId }.getOrNull() ?: Display.DEFAULT_DISPLAY

	/** Samsung DeX / Android desktop mode. */
	private fun isDesktopMode(): Boolean
	{
		val sem = runCatching { Configuration::class.java.getField("semDesktopModeEnabled").getInt(resources.configuration) == 1 }.getOrDefault(false)
		val desk = (resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_DESK
		return sem || desk
	}

	private fun displayDescription(): String =
		"display id " + displayId() + (if(displayId() == Display.DEFAULT_DISPLAY) " (built-in)" else " (external)") + ", DeX/desktop mode " +
			(if(isDesktopMode()) "yes" else "no") + ", multi-window " + (if(isInMultiWindowMode) "yes" else "no") + ", PiP " + (if(inPip) "yes" else "no")

	private fun onSessionStateChanged(state: StreamState)
	{
        if(state !== StreamStateConnected && (panelOpen || mappingOpen || lightbarOpen)) {
            panelOpen = false; mappingOpen = false; lightbarOpen = false
            syncOverlayInput("stream no longer connected")
        }
		when(state)
		{
			StreamStateConnecting, StreamStateConnected ->
			{
				LiveStream.retain(this)
				setSessionActive(true, "session " + (if(state === StreamStateConnected) "connected" else "connecting"))
				if(state === StreamStateConnected) {
					updateMonitor()
					recoverGameplayFocus("session connected")
					binding.surfaceView.post { recoverGameplayFocus("connected layout") }
				}
				if(keepBackground() && resumedNow && !serviceStarted)
					serviceStarted = StreamBackground.start(this, consoleLabel())
			}
			is StreamStateQuit, is StreamStateCreateError, is StreamStatePsnError ->
			{
				LiveStream.release()
				setSessionActive(false, "session ended")
				if(serviceStarted)
				{
					StreamBackground.stop(this)
					serviceStarted = false
				}
			}
			else -> {}
		}
		updatePipParams()
	}

	/** Keep-screen-on flag on the stream window and its views while a session is active; cleared when it ends. */
	private fun setSessionActive(active: Boolean, why: String)
	{
		val changed = active != sessionActive
		sessionActive = active
        if (changed) {
            reminderHandler.removeCallbacks(reminderTick)
            activeMinutes = 0
            if (active) reminderHandler.postDelayed(reminderTick, 60000L)
        }
		StreamBackground.pipHomeInput.update(pipHomeToken, active && inPip && !endingSession)
		binding.mainStreamLayout.keepScreenOn = active
		binding.surfaceView.keepScreenOn = active
		if(active) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
		if(changed)
			StreamBackground.log("keep-screen-on " + (if(active) "set" else "cleared") + " (" + why + "): " + displayDescription())
		updateKeepAwake()
	}

	/**
	 * What keeps the PHONE's built-in display on (Android stops delivering the controller when it is off). Stream on the phone: the window
	 * flag above, plus the optional dim. Stream on an external monitor (DeX): that flag does not hold the built-in display, so a black,
	 * minimum-brightness screen is shown on display 0 automatically (never on the monitor); if that cannot be shown, a SCREEN_DIM wake
	 * lock is held instead.
	 */
	private fun updateKeepAwake()
	{
		if(!::viewModel.isInitialized || !::binding.isInitialized)
			return
		val did = displayId()
		val external = did != Display.DEFAULT_DISPLAY
		if(!sessionActive || isFinishing)
		{
			stopKeepAwake("session not active")
			return
		}
		if(external)
		{
			setOwnDim(false)
			// NIXANI v37: no second activity on the built-in display (v34 launched a non-focusable black activity there; the system could
			// make that display the focused one, and the app then had no focused window: "Input dispatching timed out"). A SCREEN_DIM
			// wake lock keeps the built-in display on, dimmed, without any window.
			val held = StreamDim.acquireWakeLock(this)
			dimDecisionLog(true, "stream is on external display " + did + " (DeX): the built-in display is kept on, dimmed, by the SCREEN_DIM wake lock; the monitor is not dimmed", false)
			awakeLog("wake lock", "stream is on display " + did + " (external/DeX): SCREEN_DIM wake lock " + (if(held) "held" else "NOT available") + " keeps the built-in display on, no extra window or activity; " + StreamDim.defaultDisplayState(this))
		}
		else if(isDesktopMode())
		{
			// NIXANI v41: Samsung DeX on the built-in display counts as DeX: keep-awake wake lock, and the dim setting may dim the phone screen
			val held = StreamDim.acquireWakeLock(this)
			awakeLog("desktop wake lock", "desktop mode on the built-in display: keep-screen-on flag plus SCREEN_DIM wake lock " + (if(held) "held" else "NOT available") + "; " + StreamDim.defaultDisplayState(this))
			val dim = viewModel.preferences.dimPhoneScreen
			setOwnDim(dim)
			dimDecisionLog(true, "Samsung desktop mode on the built-in display", dim)
		}
		else
		{
			// NIXANI v41: normal on-phone streaming: no dimming and no wake lock, normal brightness; the screen stays awake with FLAG_KEEP_SCREEN_ON
			if(StreamDim.close())
				StreamBackground.log("keep-awake: wake lock released (the stream is on the phone, not in DeX)")
			awakeLog("window flag", "keep-screen-on flag on the stream window, no dim (not Samsung DeX) (" + displayDescription() + "); " + StreamDim.defaultDisplayState(this))
			setOwnDim(false)
			dimDecisionLog(false, "normal on-phone streaming (display " + did + ", no desktop mode)", false)
		}
		applyXrPocketBlackout("keep-awake updated")
	}

	private var lastDimDecision = ""

	/** NIXANI v41: logs the dim decision under Background: whenever it changes. */
	private fun dimDecisionLog(dex: Boolean, why: String, dimApplied: Boolean)
	{
		val text = (if(dex) "DeX" else "not DeX") + ": " + why + "; dim setting " + (if(viewModel.preferences.dimPhoneScreen) "on" else "off") +
			"; phone screen dim " + (if(dimApplied) "applied" else "not applied (normal brightness)")
		if(text == lastDimDecision)
			return
		lastDimDecision = text
		StreamBackground.log("dim decision: " + text)
	}

	private fun awakeLog(method: String, text: String)
	{
		if(method == lastAwakeMethod)
			return
		lastAwakeMethod = method
		StreamBackground.log("keep-awake: method = " + method + ": " + text)
	}

	private fun useWakeLockFallback(why: String)
	{
		val held = StreamDim.acquireWakeLock(this)
		lastAwakeMethod = "wake lock"
		StreamBackground.log("keep-awake: " + why + "; fallback SCREEN_DIM wake lock " + (if(held) "held" else "NOT available") + ", " + StreamDim.defaultDisplayState(this))
	}

	private fun stopKeepAwake(why: String)
	{
		blackPending = false
		dimHandler.removeCallbacksAndMessages(null)
		val had = StreamDim.close()
		setOwnDim(false)
		if(had || lastAwakeMethod.isNotEmpty())
			StreamBackground.log("keep-awake: released (" + why + "), " + StreamDim.defaultDisplayState(this))
		lastAwakeMethod = ""
	}

	private fun setOwnDim(on: Boolean)
	{
		if(on == ownDimmed)
			return
		ownDimmed = on
		dimHandler.removeCallbacks(redimRunnable)
		applyOwnBrightness(on)
		StreamBackground.log("dim " + (if(on) "on: window brightness 0.01 on display " + displayId() + ", tap the screen to light it up for 10 s" else "off: brightness back to the system setting"))
	}

	private fun applyOwnBrightness(dim: Boolean)
	{
		window.attributes = window.attributes.also { it.screenBrightness = if(dim) StreamDim.DIM_BRIGHTNESS else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
	}

	override fun dispatchTouchEvent(ev: MotionEvent): Boolean
	{
		if(::viewModel.isInitialized && ownDimmed && ev.actionMasked == MotionEvent.ACTION_DOWN)
		{
			applyOwnBrightness(false)
			dimHandler.removeCallbacks(redimRunnable)
			dimHandler.postDelayed(redimRunnable, StreamDim.RESTORE_MS)
			StreamBackground.log("dim: screen restored for 10 s (tap)")
		}
		return super.dispatchTouchEvent(ev)
	}

	private var lastDisplayId = -1

	/** The window may be moved between the phone and a DeX monitor; the configuration change tells us. */
	override fun onConfigurationChanged(newConfig: Configuration)
	{
		super.onConfigurationChanged(newConfig)
		if(!::viewModel.isInitialized || !::binding.isInitialized)
			return
		val id = displayId()
		if(lastDisplayId != -1 && id != lastDisplayId)
		{
			StreamBackground.log("stream window moved from display " + lastDisplayId + " to " + id + " (" + displayDescription() + ")")
			lastAwakeMethod = ""
		}
		lastDisplayId = id
		updateKeepAwake()
		applyXrPresentation("configuration changed")
	}

	/** Ends the session for real: from End session (notification, PiP), swipe-away or a closed PiP window. */
	private fun endSession(reason: String)
	{
		if(endingSession)
			return
		endingSession = true
		LiveStream.release()
		pictureStale = false
		StreamBackground.pipHomeInput.update(pipHomeToken, false)
		StreamBackground.log("ending the session: " + reason)
		runCatching { releaseAllControls("session ended: " + reason) }
		panelOpen = false
        runCatching { viewModel.session.shutdown() }
        if(sessionReachedConnected)
            showSessionReport()
		runCatching { restoreXrPocketBlackout("session ended") }
		runCatching { stopKeepAwake("session ended") }
		runCatching { StreamBackground.stop(this) }
		serviceStarted = false
		if(!reportActive())
			finishAndRemoveTask()
	}

	/** The monitor that reads the controller's HID report runs for the Edge buttons / Mute / the mapping sheet and battery status during PiP. */
	private fun updateMonitor()
	{
		// NIXANI v37: also always while the stream is on screen (or in PiP): the DualSense touchpad is read from the HID report
		val want = com.hdrdualcontroller.app.session.ControllerResumePolicy.keepMonitor(
			resumedNow, pipHid, pipFocusRecoveryPending, callHold, keepBackground(), isFinishing)
		if(want) edgeMonitor.start() else {
			edgeMonitor.stop()
			controllerCardState = DualSenseCardMonitor.State()
		}
	}

	// ---- picture-in-picture ----

	private fun pipParams(): PictureInPictureParams
	{
		val b = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))
		val rect = Rect()
		if(binding.surfaceView.getGlobalVisibleRect(rect) && !rect.isEmpty)
			b.setSourceRectHint(rect)
		val end = PendingIntent.getBroadcast(this, 2, Intent(PIP_ACTION_END).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		b.setActions(listOf(RemoteAction(Icon.createWithResource(this, R.drawable.ic_stream_end), getString(R.string.pip_action_end), getString(R.string.pip_action_end_desc), end)))
		b.setAutoEnterEnabled(pipAllowed() && viewModel.session.state.value === StreamStateConnected)
		b.setSeamlessResizeEnabled(false)
		return b.build()
	}

	private fun updatePipParams()
	{
		if(!::viewModel.isInitialized || !::binding.isInitialized)
			return
		runCatching { setPictureInPictureParams(pipParams()) }
	}

	private fun enterPip()
	{
		if(!pipAllowed())
			return
		panelOpen = false
		mappingOpen = false
		lightbarOpen = false
		// Revoke before Android starts moving focus to the launcher, not after the mode callback.
		pipEntryPending = true
		StreamBackground.pipHomeInput.update(pipHomeToken, sessionActive && !endingSession)
		syncGameplayInput("PiP requested")
		updatePointerCapture("PiP requested")
		val ok = runCatching { enterPictureInPictureMode(pipParams()) }.getOrDefault(false) || isInPictureInPictureMode
		if(!ok) {
			pipEntryPending = false
			StreamBackground.pipHomeInput.update(pipHomeToken, false)
			syncGameplayInput("PiP request refused")
			updatePointerCapture("PiP request refused")
		}
		StreamBackground.log("PiP requested from the options panel: " + (if(ok) "entering" else "refused"))
	}

	override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration)
	{
		super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
		if(!::viewModel.isInitialized)
			return
		pipEntryPending = false
		inPip = isInPictureInPictureMode
		StreamBackground.pipHomeInput.update(pipHomeToken, inPip && sessionActive && !endingSession)
		if(isInPictureInPictureMode)
		{
			syncGameplayInput("PiP entered")
			viewModel.input.hidAlways = true
			releaseAllControls("PiP entered")
			StreamBackground.log("PiP entered (" + displayDescription() + "): video/audio continue; controller belongs to Android")
			pipFocusRecoveryPending = false
			uiVisibilityHandler.removeCallbacks(pipFocusRetry)
			panelOpen = false
			mappingOpen = false
			lightbarOpen = false
			updatePointerCapture("PiP entered")
			applyPipLayout(true)
			if(pipReceiver == null)
			{
				val receiver = object: BroadcastReceiver() {
					override fun onReceive(context: Context, intent: Intent)
					{
						if(intent.action == PIP_ACTION_END)
							endSession("PiP End session action")
					}
				}
				ContextCompat.registerReceiver(this, receiver, IntentFilter(PIP_ACTION_END), ContextCompat.RECEIVER_NOT_EXPORTED)
				pipReceiver = receiver
			}
			// Keep monitoring the battery in PiP, but never forward the background HID report.
			pipHid = true
			StreamBackground.log("PiP: controller gameplay input is suspended until fullscreen has Android window focus")
			updateMonitor()
		}
		else
		{
			// A mode callback can precede onResume; CREATED alone does not mean the PiP was dismissed.
			val dismissed = isFinishing
			StreamBackground.log("PiP exited (" + (if(dismissed) "window closed" else "expanded back to the full screen") + ")")
			pipReceiver?.let { runCatching { unregisterReceiver(it) } }
			pipReceiver = null
			if(dismissed && isInteractive())
			{
				pipHid = false
				viewModel.input.hidAlways = false
				viewModel.input.onHidState(null)
				updateMonitor()
				endSession("PiP window closed")
			}
			else
			{
				preparePipReturn()
				applyPipLayout(false)
				syncGameplayInput("PiP expanded")
				restorePipFocus("PiP expanded")
			}
		}
	}

	/** The mode callback can precede onResume/window focus. Never stop the stream or restart the decoder here. */
	private fun preparePipReturn()
	{
		if(!pipHid || pipFocusRecoveryPending) return
		pipHid = false
		if(viewModel.session.state.value is StreamStateLoginPinRequest) {
			viewModel.input.hidAlways = false
			updateMonitor()
			return
		}
		pipFocusRecoveryPending = true
		pipFocusAttempts = 0
		panelOpen = false
		mappingOpen = false
		lightbarOpen = false
		viewModel.input.beginPipInputReturn()
		releaseAllControls("PiP expanded")
		viewModel.input.setGameInputSuppressed(false, "PiP expanded")
		updateMonitor()
	}

	/** Window focus is the authority for all controller sources, including raw Bluetooth HID. */
	private fun syncGameplayInput(reason: String) {
		if(!::viewModel.isInitialized) return
		val owned = ownsGameplayWindow()
		val changed = viewModel.input.windowInputActive != owned
		if(changed) {
			edgeMonitor.requestStateRefresh()
			controllerTiming.reset()
			timingDeviceId = null
			com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.reset()
		}
		viewModel.input.setWindowInputActive(owned, reason)
		updateJoystickDelivery()
		if(changed && owned) edgeMonitor.requestStateRefresh()
		controllerRouteState = viewModel.input.inputRoute()
	}

	private fun ownsGameplayWindow() = PipInputRouting.ownsForeground(
        resumedNow, windowHasFocusNow && hasWindowFocus(), pipEntryPending || inPip || isInPictureInPictureMode,
        isFinishing, topResumed, displayId() != Display.DEFAULT_DISPLAY
    )

	/** User-visible fallback: reset only controller routing, not the console or streaming session. */
	private fun recoverControllerManually() {
		if(!resumedNow || inPip || isInPictureInPictureMode || isFinishing ||
			viewModel.session.state.value !== StreamStateConnected || autoPauseInfo != null || mappingOpen || lightbarOpen) {
			controllerRecoverStatus = getString(R.string.stream_controller_recovery_unavailable)
			Toast.makeText(this, R.string.stream_controller_recovery_unavailable, Toast.LENGTH_SHORT).show()
			return
		}
		viewModel.input.setWindowInputActive(false, "manual controller recovery")
		releaseAllControls("manual controller recovery")
		syncGameplayInput("manual controller recovery")
		// Keep Stream options open so TV D-pad focus stays on Recover controller.
		edgeMonitor.requestStateRefresh()
		viewModel.input.beginControllerRecovery()
		edgeMonitor.requestStateRefresh()
		viewModel.session.isolateControllerHaptics()
		controllerRecoverStatus = getString(R.string.stream_controller_recovery_requested)
		Toast.makeText(this, R.string.stream_controller_recovery_requested, Toast.LENGTH_SHORT).show()
		if(isTvDevice) focusOptionsPanelForTv("manual controller recovery")
	}

	private fun startControllerIsolation(reason: String) {
		if(!ownsGameplayWindow() || panelOpen || mappingOpen || lightbarOpen || autoPauseInfo != null) return
		edgeMonitor.requestStateRefresh()
		viewModel.input.beginControllerRecovery()
		edgeMonitor.requestStateRefresh()
		viewModel.session.isolateControllerHaptics()
		updatePointerCapture(reason)
		recoverGameplayFocus(reason)
		updateMonitor()
	}

	/** Startup, Bluetooth reattach and fullscreen return share the same local view recovery. */
	private fun recoverGameplayFocus(reason: String) {
		if(!ownsGameplayWindow() || viewModel.session.state.value !== StreamStateConnected || panelOpen || mappingOpen ||
			lightbarOpen || autoPauseInfo != null) return
		val focused = binding.surfaceView.isAttachedToWindow && binding.surfaceView.requestFocus()
		viewModel.input.edgeLog("Controller input: focus recovery (" + reason + ") focused=" + focused)
		updatePointerCapture(reason)
	}

	/** Recover only this activity's view. Do not request OS focus from a different app or steal focus from PIN/TV dialogs. */
	private fun restorePipFocus(reason: String)
	{
		if(!pipFocusRecoveryPending || !resumedNow || inPip || isInPictureInPictureMode || isFinishing) return
		uiVisibilityHandler.removeCallbacks(pipFocusRetry)
		if(viewModel.session.state.value is StreamStateLoginPinRequest || mappingOpen || lightbarOpen || autoPauseInfo != null ||
			(isTvDevice && panelOpen))
		{
			pipFocusRecoveryPending = false
			viewModel.input.cancelPipInputReturn()
			updateMonitor()
			return
		}
		windowHasFocusNow = hasWindowFocus()
		val owned = ownsGameplayWindow()
		if(owned) {
			hideSystemUI()
			panelOpen = false
		}
		val focused = owned && binding.surfaceView.isAttachedToWindow && binding.surfaceView.requestFocus()
		if(focused)
		{
			pipFocusRecoveryPending = false
			viewModel.input.refreshConnectedInput()
			syncGameplayInput("PiP view focus restored")
			edgeMonitor.requestStateRefresh()
			updateMonitor()
			viewModel.session.refreshControllerFeedback("PiP return")
			updatePointerCapture("PiP input recovery")
			scheduleCaptureRequest("PiP input recovery", true)
			StreamBackground.log("PiP input: fullscreen view focus restored (" + reason + "); awaiting real controller events")
		}
		else if(++pipFocusAttempts < 12)
			uiVisibilityHandler.postDelayed(pipFocusRetry, 250)
		else
		{
			pipFocusRecoveryPending = false
			updateMonitor()
			StreamBackground.log("PiP input: focus not ready after retries; standard focus callbacks and input watchdog remain active")
		}
	}

	private fun applyPipLayout(pip: Boolean)
	{
		val controls = binding.root.findViewById<View>(R.id.controlsFragment)
		val pad = binding.root.findViewById<View>(R.id.touchpadOnlyFragment)
		if(pip)
		{
			controls?.visibility = View.GONE
			pad?.visibility = View.GONE
			touchLayers.values.forEach { it.releaseTouches() }
		}
		else
		{
			controls?.visibility = if(viewModel.onScreenControlsEnabled.value != false) View.VISIBLE else View.GONE
			pad?.visibility = if(viewModel.touchpadOnlyEnabled.value == true) View.VISIBLE else View.GONE
			hideSystemUI()
			if(viewModel.session.state.value !is StreamStateLoginPinRequest) binding.surfaceView.requestFocus()
		}
	}

	override fun onUserLeaveHint()
	{
		super.onUserLeaveHint()
		if(!::viewModel.isInitialized || isFinishing || endingSession || isInPictureInPictureMode || inPip)
			return
		val connected = viewModel.session.state.value === StreamStateConnected
		if(pipAllowed() && connected)
		{
			enterPip()
			if(isInPictureInPictureMode || pipEntryPending)
				return
			StreamBackground.log("PiP was not entered on Home; the session stays in the background")
		}
		else if(keepBackground() && (connected || viewModel.session.session != null))
			StreamBackground.log("Home without PiP; the session stays in the background until First Sin is opened again")
	}

	override fun onStop()
	{
		super.onStop()
		if(!::viewModel.isInitialized)
			return
		StreamBackground.log("stopped (finishing=" + isFinishing + ", PiP=" + isInPictureInPictureMode + ", screen " + (if(isInteractive()) "on" else "off") + "); the stream " + (if(isFinishing) "ends" else "keeps running"))
		// A real stop (Home on a TV that has no PiP window) drops the decoder surface. Remember that
		// so resume can reattach it. PiP itself keeps the same surface.
		if(StreamResumePolicy.markPictureStaleOnStop(isFinishing, isInPictureInPictureMode || inPip))
		{
			pictureStale = true
			viewModel.session.armPictureRecovery()
		}
		// the PiP window was closed with its X (the screen is on): that ends the session
		if((isInPictureInPictureMode || inPip || pipFocusRecoveryPending) && !isFinishing && isInteractive()) {
			// onStop may occur during fullscreen expansion; allow onResume to win.
			uiVisibilityHandler.removeCallbacks(pipDismissCheck)
			uiVisibilityHandler.postDelayed(pipDismissCheck, 1500)
		}
	}

	private val pipDismissCheck = Runnable {
		// TV launchers can leave the activity stopped without dismissing the session.
		if(isTvDevice && keepBackground()) return@Runnable
		if(!resumedNow && !isFinishing && !isDestroyed && isInteractive() && lifecycle.currentState == Lifecycle.State.CREATED)
			endSession("PiP window closed")
	}

	// NIXANI: DualSense Edge extra buttons; only polled while the stream is on screen and a mapping is set.
	private val edgeMonitor by lazy { DualSenseEdgeMonitor(this, { bits ->
		viewModel.input.onEdgeButtons(bits)
		runOnUiThread {
			val pressed = bits and com.hdrdualcontroller.app.input.MapSource.MUTE.polledBit != 0
			if(pressed && !physicalMicPressed && viewModel.input.windowInputActive && resumedNow && !mappingOpen && !lightbarOpen && !isFinishing)
				toggleHardwareMic()
			physicalMicPressed = pressed
		}
	}, { viewModel.input.edgeLog(it) }, { true }, null, { pipHid || pipFocusRecoveryPending || resumedNow || callHold }, { viewModel.input.onHidTouchpad(it) },
		{ status -> runOnUiThread { if(resumedNow || pipHid || pipFocusRecoveryPending || callHold || (keepBackground() && !isFinishing)) {
                val feedbackTransport = if(::viewModel.isInitialized) viewModel.session.controllerFeedbackTransport else null
                val incoming = if(status.connected && status.transport == "Unknown" && feedbackTransport != null)
                    status.copy(transport = feedbackTransport) else status
                val hold = com.hdrdualcontroller.app.session.ControllerResumePolicy.retainConnectedState(
                    controllerCardState.connected, incoming.connected, android.os.SystemClock.elapsedRealtime() - lastResumeAtMs)
                if(!hold) {
                    controllerCardState = incoming
                }
            } } },
		{ viewModel.input.windowInputActive }, { viewModel.input.recoveryConservative || viewModel.input.inputRoute() == "bridge" },
		{ !viewModel.input.isolatingController() },
        null, gameplaySession = true) }

	/** NIXANI v26: nothing may stay pressed when the stream pauses or the window loses focus (the UP goes to someone else). */
	/**
	 * NIXANI v31: the mapping sheet is on screen (called by the sheet itself, so it holds however it is opened). The console gets no
	 * controller input meanwhile; the live highlight keeps working (it reads the physical state) and needs the HID report for the Edge
	 * back/Fn buttons and Mute.
	 */
	private fun onMappingShown()
	{
		viewModel.input.edgeLog("Button mapping: sheet opened in stream")
		touchLayers.values.forEach { it.releaseTouches() }
		syncOverlayInput("mapping sheet opened")
		edgeMonitor.start()
		updatePointerCapture("mapping sheet opened")
	}

	// NIXANI lightbar: the lightbar sheet blocks game input exactly like the mapping sheet.
	private fun onLightbarShown()
	{
		touchLayers.values.forEach { it.releaseTouches() }
		syncOverlayInput("lightbar sheet opened")
		updatePointerCapture("lightbar sheet opened")
	}

	private fun onLightbarHidden()
	{
		touchLayers.values.forEach { it.releaseTouches() }
		syncOverlayInput("lightbar sheet closed")
		if(viewModel.session.state.value !is StreamStateLoginPinRequest) binding.surfaceView.requestFocus()
		updatePointerCapture("lightbar sheet closed")
	}

	/** The sheet is gone (Done, back, tap outside, or it left the screen): game input resumes with nothing held over. */
	private fun onMappingHidden()
	{
		viewModel.input.edgeLog("Button mapping: sheet closed in stream")
		touchLayers.values.forEach { it.releaseTouches() }
		syncOverlayInput("mapping sheet closed")
		updateMonitor()
		if(viewModel.session.state.value !is StreamStateLoginPinRequest) binding.surfaceView.requestFocus() // joystick events go to the focused view: make sure it is the stream, not the overlay
		updatePointerCapture("mapping sheet closed")
	}

	// ---- NIXANI v37: pointer capture ----
	private var pointerCaptured: Boolean? = null
	private var windowHasFocusNow = true
	private var touchpadPathLogged = false

	/**
	 * Captures the pointer while streaming so the system pointer (the DualSense touchpad shows up as a mouse over Bluetooth, and a DeX
	 * mouse) is hidden and its events reach onCapturedPointerEvent. Released while the options panel or the mapping sheet is open, so a real
	 * mouse can click them, and on pause / end.
	 */
	private fun wantPointerCapture() = viewModel.session.state.value !is StreamStateLoginPinRequest && !viewModel.input.recoveryConservative && ownsGameplayWindow() && !panelOpen && !mappingOpen && !lightbarOpen

	private var captureRetryStep = 0
	private var capturePendingWhy: String? = null
	private var captureFailuresLogged = 0
	private val captureRetryDelays = longArrayOf(300, 1000, 2500, 5000, 10000)

	private val captureRetryRunnable = Runnable {
		val why = capturePendingWhy
		capturePendingWhy = null
		if(why != null)
			requestCaptureNow(why)
	}

	/**
	 * NIXANI v39: asks for the pointer capture only when it is wanted and not held, and only a few times with growing delays (0.3, 1, 2.5, 5,
	 * 10 s) after a loss or a failed request. v37 asked again every 500 ms for as long as the capture stayed off (59 requests in one session).
	 */
	private fun scheduleCaptureRequest(why: String, resetSteps: Boolean)
	{
		if(!::binding.isInitialized || !wantPointerCapture() || binding.surfaceView.hasPointerCapture())
			return
		if(resetSteps)
		{
			captureRetryStep = 0
			uiVisibilityHandler.removeCallbacks(captureRetryRunnable)
			capturePendingWhy = null
		}
		if(capturePendingWhy != null)
			return
		if(captureRetryStep >= captureRetryDelays.size)
		{
			if(captureFailuresLogged < 3)
			{
				captureFailuresLogged++
				StreamBackground.log("input: pointer capture still not granted after " + captureRetryDelays.size + " tries (" + why + "); no more requests until the focus changes or the window is attached again")
			}
			return
		}
		capturePendingWhy = why
		uiVisibilityHandler.postDelayed(captureRetryRunnable, captureRetryDelays[captureRetryStep])
		captureRetryStep++
	}

	private fun requestCaptureNow(why: String)
	{
		if(!::binding.isInitialized || !wantPointerCapture() || binding.surfaceView.hasPointerCapture())
			return
		val focused = binding.surfaceView.hasFocus()
		val attached = binding.surfaceView.isAttachedToWindow
		val result = runCatching { if(viewModel.session.state.value !is StreamStateLoginPinRequest) binding.surfaceView.requestFocus(); binding.surfaceView.requestPointerCapture() }
		StreamBackground.log("input: pointer capture requested (" + why + ", try " + captureRetryStep + "), view focus " + (if(focused) "yes" else "no") +
			", attached " + (if(attached) "yes" else "no") + (if(result.isFailure) ", FAILED: " + result.exceptionOrNull()?.javaClass?.simpleName else "") +
			"; the grant is reported by the capture callback")
		// no grant within 1.5 s counts as a failure: try again later (with a longer delay)
		uiVisibilityHandler.postDelayed({
			if(wantPointerCapture() && !binding.surfaceView.hasPointerCapture())
			{
				StreamBackground.log("input: pointer capture request not granted within 1.5 s (" + why + ")")
				scheduleCaptureRequest("retry after " + why, false)
			}
		}, 1500)
	}

	override fun onPointerCaptureChanged(hasCapture: Boolean)
	{
		super.onPointerCaptureChanged(hasCapture)
		if(!::viewModel.isInitialized)
			return
		StreamBackground.log("input: pointer capture " + (if(hasCapture) "GRANTED" else "lost") + " (window focus " + (if(windowHasFocusNow) "yes" else "no") +
			", wanted " + (if(wantPointerCapture()) "yes" else "no") + ", display " + displayId() + ")")
		if(hasCapture)
		{
			captureRetryStep = 0
			captureFailuresLogged = 0
			uiVisibilityHandler.removeCallbacks(captureRetryRunnable)
			capturePendingWhy = null
		}
		else if(wantPointerCapture())
			scheduleCaptureRequest("capture lost while wanted", true)
	}

	private fun updatePointerCapture(reason: String)
	{
		if(!::viewModel.isInitialized || !::binding.isInitialized)
			return
		updateJoystickDelivery()
		val want = wantPointerCapture()
		if(want)
		{
			// a fresh request on focus / resume / panel closed: allowed again even if earlier tries gave up
			captureRetryStep = 0
			captureFailuresLogged = 0
			if(!binding.surfaceView.hasPointerCapture())
			{
				val result = runCatching { if(viewModel.session.state.value !is StreamStateLoginPinRequest) binding.surfaceView.requestFocus(); binding.surfaceView.requestPointerCapture() }
				if(result.isFailure)
					StreamBackground.log("input: pointer capture request FAILED (" + reason + "): " + result.exceptionOrNull()?.javaClass?.simpleName)
			}
		}
		else
		{
			uiVisibilityHandler.removeCallbacks(captureRetryRunnable)
			capturePendingWhy = null
			runCatching { binding.surfaceView.releasePointerCapture() }
		}
		if(pointerCaptured != want)
		{
			pointerCaptured = want
			viewModel.input.edgeLog("DualSense: pointer capture " + (if(want) "requested" else "released") + " (" + reason + ")")
		}
		if(!touchpadPathLogged && resumedNow)
		{
			touchpadPathLogged = true
			viewModel.input.edgeLog("DualSense: touchpad path: HID input report (click + touch points, poller) plus captured pointer events; pointer capture hides the system pointer while streaming")
		}
	}

	private val inputDiagRunnable = object: Runnable {
		override fun run()
		{
			runCatching { viewModel.input.logInputState((currentFocus?.javaClass?.simpleName ?: "none") + ", window focus " + (if(windowHasFocusNow) "yes" else "no") + ", display " + displayId()) }
			runCatching { viewModel.session.logControllerSubmissionCount() }
            if(viewModel.session.state.value === StreamStateConnected) {
                val report = com.hdrdualcontroller.app.dualsense.AndroidInputRateDiagnostics.stream.drain(android.os.SystemClock.uptimeMillis())
                viewModel.input.edgeLog(report.format() + "; unbuffered Android request=" + unbufferedJoystick +
                    "; grant not exposed by Android; not hardware polling; " +
                    com.hdrdualcontroller.app.dualsense.AndroidInputRateDiagnostics.sensors.drain(android.os.SystemClock.uptimeMillis()))
            }
			uiVisibilityHandler.postDelayed(this, INPUT_DIAG_MS)
		}
	}

	private fun releaseAllControls(reason: String)
	{
		touchLayers.values.forEach { it.releaseTouches() }
		viewModel.input.releaseAll(reason)
	}

	// DUALPLAY: micrófono del teléfono para el chat de voz de la PS5
	private val micPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
		if(granted)
			applyMicrophone(true)
		else
		{
			micEnabled = false
			Toast.makeText(this, R.string.stream_microphone_denied, Toast.LENGTH_LONG).show()
		}
	}

    private fun toggleHardwareMic() {
        val now = android.os.SystemClock.elapsedRealtime()
        if(now - lastHardwareMicToggleMs < 250) return
        lastHardwareMicToggleMs = now
        setMicrophone(!micEnabled)
    }

	private fun setMicrophone(enabled: Boolean)
	{
		if(enabled)
		{
			if(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
				applyMicrophone(true)
			else
				micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
		}
		else
		{
			micEnabled = false
			viewModel.session.setMicrophoneEnabled(false)
		}
	}

	private fun applyMicrophone(enabled: Boolean)
	{
		if(!viewModel.session.setMicrophoneEnabled(enabled) && enabled)
		{
			micEnabled = false
			Toast.makeText(this, R.string.stream_microphone_failed, Toast.LENGTH_LONG).show()
		}
		else
			micEnabled = enabled
	}

	override fun onAttachFragment(fragment: Fragment)
	{
		super.onAttachFragment(fragment)
		if(fragment is TouchControlsFragment)
		{
			// NIXANI: every touch layer is listened to under its own name. Since the Rx -> Flow migration a single controlsJob was
			// cancelled and replaced by each fragment that attached, so only the last one (the hidden touchpad-only layer) was
			// heard and the on-screen buttons and sticks never reached the console.
			val source = if(fragment is TouchpadOnlyFragment) "touchpad-only" else "on-screen"
			touchLayers[source] = fragment
			controlsJobs.remove(source)?.cancel()
			controlsJobs[source] = fragment.controllerState
				.onEach { viewModel.input.setTouchState(source, it) }
				.launchIn(lifecycleScope)
			fragment.onScreenControlsEnabled = viewModel.onScreenControlsEnabled
			if(fragment is TouchpadOnlyFragment)
				fragment.touchpadOnlyEnabled = viewModel.touchpadOnlyEnabled
		}
	}

	override fun onResume()
	{
		super.onResume()
		// Keep immersive gameplay volume on Android's media stream.
		volumeControlStream = AudioManager.STREAM_MUSIC
		applyAutoRotation()
		if(!::viewModel.isInitialized) // NIXANI: onCreate returned early (no connect info)
			return
		runCatching { PsnHolepunch.setAudioVolume(Preferences(this).gameplayVolumePercent) }
		val platformGameMode = runCatching { getSystemService(android.app.GameManager::class.java)?.gameMode }.getOrNull()
        val gameModeLabel = when(platformGameMode) {
            android.app.GameManager.GAME_MODE_STANDARD -> "standard"
            android.app.GameManager.GAME_MODE_PERFORMANCE -> "performance"
            android.app.GameManager.GAME_MODE_BATTERY -> "battery"
            android.app.GameManager.GAME_MODE_CUSTOM -> "custom"
            android.app.GameManager.GAME_MODE_UNSUPPORTED -> "unsupported"
            else -> "unavailable"
        }
        logStatus("Android Game Mode: " + gameModeLabel + " (platform-reported; Samsung Game Booster may differ)")
        viewModel.input.reloadProfile() // changes made in Settings apply at once
		reloadXrPreferences()
		if(!xrGlassesOn && !xrRefreshApplied)
			highRefreshChoice?.let { applyHighRefresh(it) } // NIXANI v33: the system may reset the refresh rate while paused
		resumedNow = true
		lastResumeAtMs = android.os.SystemClock.elapsedRealtime()
		uiVisibilityHandler.removeCallbacks(pipDismissCheck)
		callHold = false
		inPip = isInPictureInPictureMode
		StreamBackground.pipHomeInput.update(pipHomeToken, inPip && sessionActive && !endingSession)
		pipEntryPending = false
		windowHasFocusNow = hasWindowFocus()
		if(!inPip && pipHid) preparePipReturn()
		if(inPip && !pipHid) {
			viewModel.input.hidAlways = true
			pipHid = true
		}
		syncGameplayInput("onResume")
		viewModel.input.watchdogReset()
		viewModel.input.onEventsLost = { regainFocus("joystick and key events lost while the controller is used") }
		uiVisibilityHandler.removeCallbacks(watchdogRunnable)
		uiVisibilityHandler.postDelayed(watchdogRunnable, 500)
		startAutoPauseSources()
		reloadXrPreferences()
		applyXrPresentation("stream screen resumed")
		viewModel.session.syncAudioAfterResume("stream screen resumed")
		if(backgroundAudioMuted && com.hdrdualcontroller.app.stream.StreamBackgroundAudioPolicy.shouldUnmuteOnResume(autoPauseLogic.paused))
		{
			runCatching { com.hdrdualcontroller.app.lib.PsnHolepunch.setAudioMuted(false) }
			backgroundAudioMuted = false
			StreamBackground.log("background audio unmuted after resume")
		}
		runCatching {
			val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
			dm.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
			StreamBackground.log("focus: displays at resume: " + displaysSummary() + "; stream window focus " + (if(hasWindowFocus()) "yes" else "no"))
		}
		updateMonitor()
		StreamBackground.log("resumed (stream kept running: " + (if(viewModel.session.session != null) "yes" else "no, reconnecting") + ", " + displayDescription() + ")")
		com.hdrdualcontroller.app.dualsense.AndroidInputRateDiagnostics.stream.reset(android.os.SystemClock.uptimeMillis())
        com.hdrdualcontroller.app.dualsense.AndroidInputRateDiagnostics.sensors.reset(android.os.SystemClock.uptimeMillis())
        // onPause removes all UI callbacks. Away telemetry/adaptation must restart even when overlay is off.
        if(viewModel.session.connectInfo.psnDuid != null && (statusOverlayOn || viewModel.session.adaptiveAwayEnabled())) {
            uiVisibilityHandler.removeCallbacks(statusRefreshRunnable)
            uiVisibilityHandler.post(statusRefreshRunnable)
        }
        uiVisibilityHandler.removeCallbacks(inputDiagRunnable)
		uiVisibilityHandler.postDelayed(inputDiagRunnable, INPUT_DIAG_MS)
		if(viewModel.session.session == null)
			micEnabled = false // only a new session starts muted; preserve the existing mic state across PiP
		applyControlsOpacity()
		hideSystemUI()
		if(!reportActive() && (viewModel.session.state.value === StreamStateIdle || viewModel.session.state.value === StreamStateConnecting))
			viewModel.session.resume()
		updatePointerCapture("resumed")
		restorePipFocus("onResume")
		recoverGameplayFocus("resumed")
		updateKeepAwake()
		updatePipParams()
		if(keepBackground() && !serviceStarted && sessionActive && viewModel.session.session != null)
			serviceStarted = StreamBackground.start(this, consoleLabel())
		if(hasResumedStreamScreen && (pictureStale || viewModel.session.pictureLost()))
			schedulePictureRecovery("resumed after leaving the stream")
        hasResumedStreamScreen = true
		startPictureWatchdog()
		if(statusOverlayOn)
			setStatusOverlay(true, log = true) // NIXANI: logs "Status overlay: on" once the stream screen is shown
	}

	private val pictureRecoveryHandler = Handler(Looper.getMainLooper())
	private val pictureWatchdog = object: Runnable {
		override fun run()
		{
			if(!::viewModel.isInitialized || !resumedNow || isFinishing || isDestroyed || inPip || isInPictureInPictureMode)
				return
			if(viewModel.session.session != null && viewModel.session.pictureLost())
			{
				pictureStale = true
				schedulePictureRecovery("decoder missing while the stream is visible")
			}
			pictureRecoveryHandler.postDelayed(this, 400)
		}
	}

	private fun startPictureWatchdog()
	{
		pictureRecoveryHandler.removeCallbacks(pictureWatchdog)
		pictureRecoveryHandler.postDelayed(pictureWatchdog, 400)
	}

	/** Rebuild the decoder on the current surface and request an IDR. Does not open a second session. */
	private fun schedulePictureRecovery(reason: String)
	{
		if(!::viewModel.isInitialized || !::binding.isInitialized)
			return
		if(!pictureStale && !viewModel.session.pictureLost())
			return
		pictureStale = true
		val attempt = object: Runnable {
			var tries = 0
			override fun run()
			{
				if(!resumedNow || isFinishing || isDestroyed || inPip || isInPictureInPictureMode)
					return
				val surface = binding.surfaceView.holder.surface
				val frame = binding.surfaceView.holder.surfaceFrame
                val recovered = viewModel.session.recoverPicture(surface, frame.width(), frame.height(), reason)
				if(recovered && !viewModel.session.pictureLost())
				{
					pictureStale = false
					StreamBackground.log("picture recovery accepted (" + reason + ")")
					return
				}
				if(++tries < 20)
					pictureRecoveryHandler.postDelayed(this, 250)
			}
		}
		pictureRecoveryHandler.removeCallbacksAndMessages(null)
		pictureRecoveryHandler.post(attempt)
		startPictureWatchdog()
	}

	override fun onPause()
	{
		// Revoke before Lifecycle observers run or the launcher receives input.
		resumedNow = false
		if(isFinishing && ::viewModel.isInitialized) LiveStream.release()
		if(::viewModel.isInitialized) syncGameplayInput("onPause")
		super.onPause()
		uiVisibilityHandler.removeCallbacksAndMessages(null)
		pictureRecoveryHandler.removeCallbacksAndMessages(null)
		if(!::viewModel.isInitialized)
			return
		// Do not cancel a pending PiP return just because the mode callback arrived before onResume.
		callHold = keepBackground() && !isFinishing && !isInPictureInPictureMode && sessionActive && callActive()
		if(sessionActive)
			uiVisibilityHandler.postDelayed(watchdogRunnable, 500)
		if(callHold)
		{
			StreamBackground.log("focus: stream screen paused behind a call (" + audioModeName() + "): the stream keeps running; gameplay controller input stays neutral until this window regains focus")
		}
		runCatching { (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).unregisterDisplayListener(displayListener) }
		runCatching { restoreXrPocketBlackout("stream paused") }
		runCatching { updatePointerCapture("paused") }
		runCatching { viewModel.input.onHidTouchpad(null) }
		runCatching { updateMonitor() }
		runCatching { releaseAllControls("stream paused") } // nothing stays held and a neutral state goes to the console
		if(keepBackground() && !isFinishing)
		{
			StreamBackground.log("paused (PiP=" + isInPictureInPictureMode + ", " + displayDescription() + "): the stream keeps running in the background")
			if(com.hdrdualcontroller.app.stream.StreamBackgroundAudioPolicy.shouldMuteOutput(
					keepBackground(), isFinishing, isInPictureInPictureMode || inPip, isTvDevice, autoPauseLogic.paused))
			{
				runCatching { com.hdrdualcontroller.app.lib.PsnHolepunch.setAudioMuted(true) }
				backgroundAudioMuted = true
				StreamBackground.log("background audio muted while the TV launcher is in front")
			}
		}
		else
		{
			StreamBackground.log("paused: the stream is stopped (" + (if(isFinishing) "closing" else "Keep streaming in background is off") + ")")
			viewModel.session.pause()
		}
	}

	override fun onDestroy()
	{
		sessionReportJob?.cancel()
		if(!isChangingConfigurations && ::viewModel.isInitialized) LiveStream.release()
		StreamBackground.pipHomeInput.update(pipHomeToken, false)
		reminderHandler.removeCallbacks(reminderTick)
        if(wifiScanRegistered) runCatching { unregisterReceiver(wifiScanReceiver) }
        wifiScanRegistered = false
        super.onDestroy()
		// NIXANI: no runnable may fire on a destroyed window; and viewModel is a lateinit that does not exist when onCreate
		// finished the activity because the intent had no connect info (this used to throw UninitializedPropertyAccessException).
		uiVisibilityHandler.removeCallbacksAndMessages(null)
		pictureRecoveryHandler.removeCallbacksAndMessages(null)
		if(::viewModel.isInitialized)
		{
			runCatching { flushStatusLog() }
			runCatching { updatePointerCapture("stream closed") }
			pipFocusRecoveryPending = false
			runCatching { viewModel.input.hidAlways = false }
			runCatching { releaseAllControls("stream closed") }
			runCatching { edgeMonitor.stop() }
			runCatching { viewModel.input.setGameInputSuppressed(false, "stream closed") }
			runCatching { StreamBackground.log("stream screen closed (finishing=" + isFinishing + "); stopping background service, keep-awake and dim") }
			runCatching { restoreXrPocketBlackout("stream closed") }
			runCatching { stopKeepAwake("stream closed") }
			runCatching { unregisterHeadsetPlugWatch() }
			runCatching { stopAutoPauseSources() }
			runCatching { pipReceiver?.let { unregisterReceiver(it) } }
			pipReceiver = null
			if(!isChangingConfigurations)
			{
				runCatching { StreamBackground.stop(this) }
				StreamBackground.endHandler = null
				StreamBackground.logSink = null
			}
			viewModel.session.sessionStartedCallback = null // the session outlives this activity for a moment (background teardown)
		}
		controlsJobs.values.forEach { it.cancel() }
		controlsJobs.clear()
		touchLayers.clear()
	}

	// ---- NIXANI: status overlay ----

	private fun overlayMode() = StreamOverlayMode.from(statusOverlayOn, statusMini)

	private fun applyOverlayMode(mode: StreamOverlayMode)
	{
		val wasVisible = statusOverlayOn
		statusOverlayOn = mode.overlayOn()
		statusMini = mode.mini()
		Preferences(this).statusOverlayEnabled = statusOverlayOn
		viewModel.preferences.statusOverlayMini = statusMini
		// Presentation changes do not restart a live telemetry sample window.
		uiVisibilityHandler.removeCallbacks(statusRefreshRunnable)
		if(wasVisible != statusOverlayOn && !viewModel.session.adaptiveAwayEnabled()) {
			statusPrevSample = null
			statusRates = null
		}
		if(statusOverlayOn || viewModel.session.adaptiveAwayEnabled()) {
			if(statusPrevSample == null) updateStatusLines()
			uiVisibilityHandler.postDelayed(statusRefreshRunnable, STATUS_REFRESH_MS)
		}
		logStatus("Status overlay: " + mode.name.lowercase() + ", size=" + arrayOf("small", "medium", "large")[statusSize])
	}

	private fun applyStatusMini(enabled: Boolean)
	{
		applyOverlayMode(if(enabled) StreamOverlayMode.MINI else if(statusOverlayOn) StreamOverlayMode.FULL else StreamOverlayMode.OFF)
	}

	private fun setStatusOverlay(enabled: Boolean, log: Boolean)
	{
		if(!enabled)
			applyOverlayMode(StreamOverlayMode.OFF)
		else if(statusMini)
			applyOverlayMode(StreamOverlayMode.MINI)
		else
			applyOverlayMode(StreamOverlayMode.FULL)
		if(!log)
			return
	}

	/** Small -> Medium -> Large -> Small. */
	private fun cycleStatusSize() = applyStatusSize((statusSize + 1) % 3)

	private fun applyStatusSize(size: Int)
	{
		statusSize = size.coerceIn(0, 2)
		Preferences(this).statusOverlaySize = statusSize
		logStatus("Status overlay: size=" + arrayOf("small", "medium", "large")[statusSize])
		if(statusOverlayOn)
			updateStatusLines()
	}

	private fun moveStatusCorner() = applyStatusCorner(
		if(statusMini) OverlayLayoutPolicy.nextMiniBand(statusCorner) else (statusCorner + 1) % 4)

	private fun applyStatusCorner(corner: Int)
	{
		statusCorner = corner.coerceIn(0, 3)
		Preferences(this).statusOverlayCorner = statusCorner
		logStatus("Status overlay: corner=" + arrayOf("top-left", "top-right", "bottom-right", "bottom-left")[statusCorner])
	}

	// NIXANI v33: layered request for a high refresh rate (window mode id + window refresh rate + surface frame-rate vote)
	private var highRefreshChoice: LatencyDisplay.Choice? = null

	@Suppress("DEPRECATION")
	private fun applyHighRefresh(choice: LatencyDisplay.Choice)
	{
		highRefreshChoice = choice
		runCatching {
			window.attributes = window.attributes.also {
				it.preferredDisplayModeId = choice.modeId
				it.preferredRefreshRate = choice.refresh
			}
		}
		runCatching {
			binding.surfaceView.holder.surface?.takeIf { it.isValid }?.setFrameRate(
				choice.refresh, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ALWAYS)
		}
		runCatching { viewModel.session.reapplyDisplayRefreshHint() }
	}

	@Suppress("DEPRECATION")
	private fun checkHighRefresh(choice: LatencyDisplay.Choice, delayMs: Long)
	{
		if(xrGlassesOn || isFinishing || highRefreshChoice !== choice) return
		val d = display ?: return
		val mode = d.mode
		val power = runCatching { (getSystemService(POWER_SERVICE) as PowerManager) }.getOrNull()
		val save = power?.isPowerSaveMode ?: false
		val sustained = runCatching { power?.isSustainedPerformanceModeSupported ?: false }.getOrNull()
		val ok = d.refreshRate >= choice.refresh - 1f
		logStatus("Latency: display after " + (delayMs / 1000) + " s: " + Math.round(d.refreshRate) + " Hz (mode " + mode.modeId + ", "
			+ mode.physicalWidth + "x" + mode.physicalHeight + "), wanted " + Math.round(choice.refresh) + " Hz (mode " + choice.modeId + ")"
			+ ", window preferred mode " + window.attributes.preferredDisplayModeId + " / refresh " + Math.round(window.attributes.preferredRefreshRate)
			+ ", battery saver " + (if(save) "on" else "off")
			+ ", window colorMode " + (if(window.colorMode == ActivityInfo.COLOR_MODE_HDR) "HDR" else "default") + ", Samsung refresh_rate_mode "
			+ (runCatching { android.provider.Settings.System.getString(contentResolver, "refresh_rate_mode") }.getOrNull() ?: "n/a")
			+ ", modes " + (runCatching { d.supportedModes.joinToString("/") { Math.round(it.refreshRate).toString() + "@" + it.physicalWidth + "x" + it.physicalHeight } }.getOrNull() ?: "?")
			+ (if(ok) ": applied" else ": not applied" + (if(save) " (battery saver can cap the refresh rate)" else " (the system kept its own choice; asking again. Samsung only allows 120 Hz when Settings > Display > Motion smoothness is Adaptive, and may hold HDR video at 60 Hz)")))
		if(!ok && delayMs < 20000L)
			applyHighRefresh(choice)
	}

	private val pendingStatusLog = ArrayList<String>()

	private fun logStatus(text: String)
	{
		android.util.Log.i("DualPlay", text)
		pendingStatusLog += text
		flushStatusLog()
	}

	/** The native session may not exist yet (connecting); lines wait until it does. */
	private fun flushStatusLog()
	{
		val session = viewModel.session.session ?: return
		for(line in pendingStatusLog)
			runCatching { session.log(0, line) }
		pendingStatusLog.clear()
	}

	private fun updateStatusLines()
	{
		flushStatusLog()
		val transport = viewModel.session.controllerFeedbackTransport
        if(controllerCardState.connected && controllerCardState.transport == "Unknown" && !transport.isNullOrBlank())
            controllerCardState = controllerCardState.copy(transport = transport)
        val connectInfo = viewModel.session.connectInfo
        val state = viewModel.session.state.value ?: StreamStateIdle
		val connected = state is StreamStateConnected
		val away = connectInfo.psnDuid != null
        val sampleTime = android.os.SystemClock.elapsedRealtime()
        var fresh: AwayTelemetryFreshness.State? = null
        val raw = if(connected) runCatching { viewModel.session.session?.getStreamStats() }.getOrNull() else null
		if(raw != null && raw.size >= 7)
		{
			val now = StreamStatsSample(
				timeMs = if(away) sampleTime else android.os.SystemClock.elapsedRealtime(),
				rttUs = raw[0], videoBytes = raw[1], framesAssembled = raw[2], framesLost = (raw[3] - (raw.getOrNull(20) ?: 0L)).coerceAtLeast(0L),
				framesSubmitted = raw[4], framesDecoded = raw[5], lossHundredths = raw[6],
				packetsReceivedTotal = raw.getOrNull(18), packetsLostTotal = raw.getOrNull(19),
				decoderRejectsTotal = raw.getOrNull(21), lateRenderDropsTotal = raw.getOrNull(22), releaseFailuresTotal = raw.getOrNull(32))
			if(statusPrevSample == null || statusBitrateOrigin?.let { now.videoBytes < it.videoBytes } != false) statusBitrateOrigin = now
            statusBitrateAverage = StreamStatsMath.rates(statusBitrateOrigin, now).bitrateKbps
            val rates = StreamStatsMath.rates(statusPrevSample, now)
            if(!away && (rates.rttMs ?: 0.0) >= 50.0 && sampleTime - lastRttSpikeLog >= 1000L) {
                lastRttSpikeLog = sampleTime
                val wifi = runCatching { applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)?.connectionInfo }.getOrNull()
                logStatus("RTT_SPIKE ms=" + rates.rttMs + " wifi_rssi=" + wifi?.rssi + " wifi_frequency_mhz=" + wifi?.frequency +
                    " wifi_link_mbps=" + wifi?.linkSpeed + " scan_notice_age_ms=" +
                    (if(lastWifiScanNoticeMs == 0L) "unobserved" else (android.os.SystemClock.elapsedRealtime() - lastWifiScanNoticeMs).toString()) + " " + com.hdrdualcontroller.app.dualsense.BtInputHealth.diagnostics() +
                    " cause=unconfirmed; scan/coexistence requires system-level evidence")
            }
            if(sampleTime - lastBitrateComparisonMs >= 5000 && rates.bitrateKbps != null) {
                lastBitrateComparisonMs = sampleTime
                logStatus("Bitrate overlay: live_mbps=" + (rates.bitrateKbps / 1000.0) + " session_avg_kbps=" + statusBitrateAverage +
                    " requested_kbps=" + connectInfo.videoProfile.bitrate + " (received video payload, not link capacity)")
            }
            val prior = statusPrevSample
            val receivedDelta = now.packetsReceivedTotal?.let { current -> prior?.packetsReceivedTotal?.let { current - it } }
            val lostDelta = now.packetsLostTotal?.let { current -> prior?.packetsLostTotal?.let { current - it } }
            statusLossMeasured = receivedDelta != null && lostDelta != null && receivedDelta >= 0 && lostDelta >= 0 && (receivedDelta > 0 || lostDelta > 0)
			val oldRelease = statusRaw?.getOrNull(27)
			val newRelease = raw.getOrNull(27)
			val priorTime = statusPrevSample?.timeMs
			statusSurfaceFps = if(oldRelease != null && newRelease != null && priorTime != null && now.timeMs > priorTime && newRelease >= oldRelease)
				(newRelease - oldRelease) * 1000.0 / (now.timeMs - priorTime) else null
			// Fresh counters only; never retain a stale good rate.
			if(away) {
                val packetTotal = now.packetsReceivedTotal?.let { received -> now.packetsLostTotal?.let { received + it } }
                val observed = awayFreshness.observe(sampleTime, packetTotal, now.videoBytes, now.framesDecoded,
                    raw.getOrNull(25), raw.getOrNull(39), rates.rttMs, raw.getOrNull(41))
                fresh = observed
                statusRates = rates.copy(
                    rttMs = rates.rttMs.takeIf { observed.rtt },
                    bitrateKbps = rates.bitrateKbps.takeIf { observed.video },
                    receivedFps = rates.receivedFps.takeIf { observed.video },
                    decodedFps = rates.decodedFps.takeIf { observed.decode },
                    lostFps = rates.lostFps.takeIf { observed.packets },
                    decoderDroppedFps = rates.decoderDroppedFps.takeIf { observed.decode })
                statusLossMeasured = statusLossMeasured && observed.packets
                if(!observed.decode) statusSurfaceFps = null
            } else statusRates = rates
			statusPrevSample = now
			statusRaw = raw
		}
		else
		{
            metricWindow.clear()
            if(away && connected) fresh = awayFreshness.observe(sampleTime, null, null, null, null, null, null)
            else if(away) awayFreshness.reset()
            statusLossMeasured = false
            statusRaw = null
			statusPrevSample = null
			statusRates = null
			statusSurfaceFps = null
		}
		val rates = statusRates
		val unknown = if(away && connected && fresh?.expired == true) "stale" else getString(R.string.stream_status_unknown)
        if(away && viewModel.session.adaptiveAwayEnabled()) {
            val safeToSwitch = connected && ownsGameplayWindow() && !endingSession && !panelOpen &&
                !mappingOpen && !lightbarOpen && autoPauseInfo == null && !isInPictureInPictureMode
            if(viewModel.session.considerAwayResolution(sampleTime, rates, statusLossMeasured, safeToSwitch)) {
                statusPrevSample = null; statusRaw = null; statusRates = null; awayFreshness.reset()
                sessionReachedConnected = false
                micEnabled = false // each new native session starts muted
                return
            }
        }
		fun f1(v: Double?) = v?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: unknown
		fun f2(v: Double?) = v?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: unknown
		val profile = connectInfo.videoProfile
		val stateLabel = getString(when(state)
		{
			is StreamStateConnected -> R.string.stream_status_state_connected
			is StreamStateConnecting, is StreamStateIdle -> R.string.stream_status_state_connecting
			is StreamStateLoginPinRequest -> R.string.stream_status_state_waiting_pin
			else -> R.string.stream_status_state_error
		})
		val stability = StreamStatsMath.stability(connected, rates?.lossPercent ?: 0.0, rates?.lostFps)
		val dropped = rates?.let {
            if(away && (it.lostFps == null || it.decoderDroppedFps == null)) null
            else (it.lostFps ?: 0.0) + (it.decoderDroppedFps ?: 0.0)
        }
		statusLines = listOf(
			getString(R.string.stream_status_line_state, stateLabel),
			getString(R.string.stream_status_line_mode, getString(if(connectInfo.psnDuid != null) R.string.stream_status_mode_internet else R.string.stream_status_mode_remote_play)),
			getString(R.string.stream_status_line_target, if(connectInfo.ps5) "PS5" else "PS4"),
			if(away) "Requested video: " + profile.width + "x" + profile.height + "@" + profile.maxFPS else getString(R.string.stream_status_line_video, profile.width, profile.height, profile.maxFPS),
			getString(R.string.stream_status_line_codec, when(profile.codec) { Codec.CODEC_H264 -> "H264"; Codec.CODEC_H265 -> "H265"; else -> "H265 HDR" }),
			getString(R.string.stream_status_line_bitrate, f2(rates?.bitrateKbps?.let { it / 1000.0 })) + " · avg " + f2(statusBitrateAverage?.let { it / 1000.0 }) + " Mbps",
			getString(R.string.stream_status_line_latency, rates?.rttMs?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: unknown),
			getString(R.string.stream_status_line_loss, f1(if(connected && statusLossMeasured) rates?.lossPercent else null)),
			getString(R.string.stream_status_line_fps, f1(rates?.decodedFps), f1(dropped)),
			getString(R.string.stream_status_line_stability, if(away && connected && (!statusLossMeasured || fresh?.rtt != true)) unknown else getString(when(stability) {
				StreamStability.GOOD -> R.string.stream_status_stability_good
				StreamStability.FAIR -> R.string.stream_status_stability_fair
				StreamStability.POOR -> R.string.stream_status_stability_poor })),
			getString(R.string.stream_status_line_audio, getString(if(micEnabled) R.string.stream_status_audio_android_mic else R.string.stream_status_audio_android)),
		)
		// Small size: bitrate, latency, packet loss and fps only
		statusCompactLines = statusLines.subList(5, 9)
        if(away && connected) {
            val jitterLine = "Audio PCM arrival jitter: " + f2(raw?.getOrNull(40)?.takeIf { fresh?.pcmFresh == true }?.div(10.0)) + " ms"
            statusLines = statusLines + listOf(jitterLine, "ACK RTT variation: " + f2(fresh?.variation) + " ms")
            statusCompactLines = statusCompactLines + jitterLine
        }
        val ratings = mutableMapOf<String, MetricHealth>()
        fun rateLine(line: String, key: String, rating: MetricHealth) {
            ratings[line] = metricWindow.update(key, rating)
        }
        val bitrateHealth = MetricHealth.bitrate(rates?.bitrateKbps, profile.bitrate, rates?.decodedFps, profile.maxFPS, rates?.lossPercent?.takeIf { statusLossMeasured })
        val rttHealth = MetricHealth.rtt(rates?.rttMs, connectInfo.psnDuid != null)
        val lossHealth = MetricHealth.loss(rates?.lossPercent?.takeIf { statusLossMeasured })
        val fpsHealth = MetricHealth.fps(rates?.decodedFps, profile.maxFPS)
        rateLine(statusLines[5], "base-bitrate", bitrateHealth)
        rateLine(statusLines[6], "base-rtt", rttHealth)
        rateLine(statusLines[7], "base-loss", lossHealth)
        rateLine(statusLines[8], "base-fps", fpsHealth)
		if(connected) {
			val link = runCatching { BitrateAuto.readLink(this) }.getOrNull()
			val hint = link?.linkMbps?.let { "$it Mbps" } ?: unknown
			val consoleTarget = raw?.getOrNull(16)?.takeIf { it > 0 }?.let { "$it kbps" } ?: unknown
			statusLines = statusLines + listOf(
				getString(R.string.stream_v487_network, link?.label ?: unknown, hint),
				getString(R.string.stream_v487_bitrate_target, profile.bitrate, consoleTarget),
				getString(R.string.stream_v489_advisory, viewModel.session.advisoryKbps?.let { "$it kbps" } ?: if(viewModel.preferences.bitrate != null) getString(R.string.stream_v49_manual) else unknown),
				getString(R.string.stream_v49_upload_evidence, BitrateAuto.uploadEvidence(this)?.let { "$it kbps" } ?: unknown),
                "Thermal: " + viewModel.session.thermalSnapshot.label + "; peak " + viewModel.session.thermalSnapshot.peak.name.lowercase())
		}

		// NIXANI v36: performance stats (Settings "Show performance stats in status overlay", default on)
		if(viewModel.preferences.statusPerformanceEnabled)
		{
			val rawNow = if(connected) statusRaw else null
			fun ext(i: Int): Long? {
                if(away && ((i in listOf(11, 12, 13, 14, 29, 30) && fresh?.decode != true) ||
                        (i in listOf(7, 8, 3) && fresh?.packets != true) ||
                        (i in listOf(9,10) && fresh?.video != true))) return null
                return rawNow?.takeIf { it.size > i }?.get(i)
            }
			val perf = PerfStats(
				reqWidth = profile.width, reqHeight = profile.height, reqFps = profile.maxFPS,
				streamWidth = ext(9)?.toInt(), streamHeight = ext(10)?.toInt(),
				decodedWidth = ext(11)?.toInt(), decodedHeight = ext(12)?.toInt(),
				decodedFps = rates?.decodedFps, receivedFps = rates?.receivedFps,
				bitrateKbps = rates?.bitrateKbps, requestedKbps = profile.bitrate, bitrateAuto = viewModel.preferences.bitrate == null,
				rttMs = rates?.rttMs, lossPercent = if(connected && statusLossMeasured) rates?.lossPercent else null,
				fecRecovered = ext(7), fecFailed = ext(8), framesLost = ext(3),
				decodeAvgMs = ext(13)?.takeIf { it > 0 }?.let { it / 1000.0 }, decodeP95Ms = ext(14)?.takeIf { it > 0 }?.let { it / 1000.0 },
				displayHz = runCatching { display?.refreshRate?.toDouble() }.getOrNull(),
				audioBufferMs = ext(15)?.takeIf { it > 0 }?.let { it / 10.0 })
			val labels = PerfLabels(
				unknown = unknown, auto = getString(R.string.stream_perf_auto),
				resolution = getString(R.string.stream_perf_resolution), fps = getString(R.string.stream_perf_fps),
				bitrate = getString(R.string.stream_perf_bitrate), rtt = getString(R.string.stream_perf_rtt),
				loss = getString(R.string.stream_perf_loss), decode = getString(R.string.stream_perf_decode),
				display = getString(R.string.stream_perf_display))
			val old = statusLines + listOf("Surface release: " + f1(statusSurfaceFps) + " fps; slowest 1%: " +
				f1(ext(30)?.takeIf { it > 0 }?.div(1000.0)) + " fps; max gap: " +
				f1(ext(29)?.takeIf { it > 0 }?.div(1000.0)) + " ms")
			val detailed = StatusPerformance.largeLines(perf, labels)
            statusLines = old + detailed
            viewModel.session.fsrTimingLine.takeIf { viewModel.session.fsrActive() && it.isNotBlank() }?.let {
                statusLines = statusLines + it
            }
            // Keep compact metrics individually colored instead of painting one mixed-quality summary.
            rateLine(detailed[1], "detail-fps", fpsHealth)
            rateLine(detailed[2], "detail-bitrate", bitrateHealth)
            rateLine(detailed[3], "detail-rtt", rttHealth)
            rateLine(detailed[4], "detail-loss", lossHealth)
            rateLine(detailed[5], "detail-decode", MetricHealth.lower(perf.decodeP95Ms, 1000.0 / profile.maxFPS, 2000.0 / profile.maxFPS))
            rateLine(detailed[6], "detail-audio", MetricHealth.lower(perf.audioBufferMs, 45.0, 80.0))
            rateLine(old.last(), "surface", MetricHealth.fps(statusSurfaceFps, profile.maxFPS))
			if(connected && rawNow != null && rawNow.size >= 16 && !statusPerfLogged)
			{
				statusPerfLogged = true
				logStatus("Status overlay: performance stats available: resolution requested " + profile.width + "x" + profile.height +
					", received " + (if(rawNow[9] > 0) rawNow[9].toString() + "x" + rawNow[10] else "not yet") + ", decoded " + (if(rawNow[11] > 0) rawNow[11].toString() + "x" + rawNow[12] else "not yet") +
					"; fps requested/decoded/received; bitrate measured and requested " + profile.bitrate + " kbps (Auto " + (if(viewModel.preferences.bitrate == null) "on" else "off") +
					"); RTT live control ACK (Away stale after 2 s, Local unchanged); startup probe separate; packet loss + FEC recovered/failed + lost frames; decode time avg/p95 (last 5 s window); display Hz; audio buffer ms")
			}
		}
		if(viewModel.session.fsrActive())
			viewModel.session.fsrTimingLine.takeIf { it.isNotBlank() && it !in statusLines }?.let {
				statusLines = statusLines + it
			}
		val batteryText = MiniOverlayFormat.batteryValue(controllerCardState.connected, controllerCardState.batteryPercent, controllerCardState.charging)
		val liveNetwork = if(connected) runCatching { BitrateAuto.readLink(this).label }.getOrNull() else null
		if(!liveNetwork.isNullOrBlank() && liveNetwork != "Unknown") lastNetworkLabel = liveNetwork
		val networkText = MiniOverlayFormat.networkValue(liveNetwork, lastNetworkLabel)
		val rttText = rates?.rttMs?.let { String.format(java.util.Locale.US, "%.1f", it) } ?: unknown
		statusMiniLines = MiniOverlayFormat.lines(
			f1(rates?.decodedFps),
			f2(rates?.bitrateKbps?.let { it / 1000.0 }),
			rttText,
			f1(if(connected && statusLossMeasured) rates?.lossPercent else null),
			batteryText,
			networkText)
		val rawNow = if(connected) statusRaw else null
		val decodedW = rawNow?.getOrNull(11)?.takeIf { !away || fresh?.decode == true }?.toInt()
		val decodedH = rawNow?.getOrNull(12)?.takeIf { !away || fresh?.decode == true }?.toInt()
		val streamW = rawNow?.getOrNull(9)?.takeIf { !away || fresh?.video == true }?.toInt()
		val streamH = rawNow?.getOrNull(10)?.takeIf { !away || fresh?.video == true }?.toInt()
		val resolution = MiniOverlayFormat.resolutionLabel(decodedW, decodedH)
			?: MiniOverlayFormat.resolutionLabel(streamW, streamH)
			?: if(away) null else MiniOverlayFormat.resolutionLabel(profile.width, profile.height)
		val codecLabel = when(profile.codec) {
			Codec.CODEC_H264 -> "H264"
			Codec.CODEC_H265 -> "HEVC"
			else -> MiniOverlayFormat.hdrCodecLabel(rawNow?.getOrNull(35))
		}
		val pipeline = MiniOverlayFormat.pipelineLabel(
			resolution, codecLabel, viewModel.session.fsrActive(), viewModel.session.fsrActive())
		statusMiniBar = MiniOverlayFormat.bar(
			pipeline,
			rttText.takeIf { it != unknown || (away && it == "stale") },
			f2(rates?.bitrateKbps?.let { it / 1000.0 }).takeIf { it != unknown || (away && it == "stale") },
			f1(if(connected && statusLossMeasured) rates?.lossPercent else null).takeIf { it != unknown || (away && it == "stale") },
			f1(rates?.decodedFps).takeIf { it != unknown || (away && it == "stale") },
			batteryText,
			networkText,
			decodeMs = MiniOverlayFormat.liveDecodeMs(rawNow?.getOrNull(33), rawNow?.getOrNull(34), rates?.decodedFps)
                ?.let { f2(it) } ?: unknown.takeIf { away && it == "stale" })
        if(away && connected) {
            val jitter = f2(raw?.getOrNull(40)?.takeIf { fresh?.pcmFresh == true }?.div(10.0))
            statusMiniBar += " | PCM jitter " + jitter + " ms | Drops " + f1(dropped) + "/s"
            statusMiniLines = statusMiniLines + listOf("PCM jitter " + jitter + " ms", "Drops " + f1(dropped) + "/s")
        }
		rateLine(statusMiniLines[0], "mini-fps", fpsHealth)
		rateLine(statusMiniLines[1], "mini-bitrate", bitrateHealth)
		rateLine(statusMiniLines[2], "mini-rtt", rttHealth)
		rateLine(statusMiniLines[3], "mini-loss", lossHealth)
        statusRatings = ratings
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		// Keep the original ConnectInfo for this live stream, including activity recreation.
		// The notification and repeated Play taps must not create a second native session.
		if(!::viewModel.isInitialized || endingSession)
			return
		val state = viewModel.session.state.value
		val live = state === StreamStateConnecting || state === StreamStateConnected || state is StreamStateLoginPinRequest ||
			(viewModel.session.session != null && state !is StreamStateQuit && state !is StreamStateCreateError &&
				state !is StreamStatePsnError && state !== StreamStateIdle)
		if(live) {
			StreamBackground.log("Stream activity reused; keeping the existing session and restoring the picture")
			pictureStale = true
			viewModel.session.armPictureRecovery()
			if(!isInPictureInPictureMode)
			{
				schedulePictureRecovery("stream reopened")
				recoverGameplayFocus("stream reopened")
				startPictureWatchdog()
			}
			return
		}
		val incoming = IntentCompat.getParcelableExtra(intent, EXTRA_CONNECT_INFO, ConnectInfo::class.java)
		if(incoming != null && !isFinishing)
		{
			StreamBackground.log("No live session; opening the requested connection")
			setIntent(intent)
			LiveStream.release()
			window.decorView.post {
				if(isFinishing || isDestroyed) return@post
				runCatching { viewModelStore.clear() }
				recreate()
			}
		}
	}

	private fun reconnect()
	{
		sessionReportJob?.cancel()
		sessionReportJob = null
		sessionReportLoading = false
		sessionReport = null
		sessionReachedConnected = false
		viewModel.session.shutdown()
		viewModel.session.resume()
	}

	private val hideSystemUIRunnable = Runnable { hideSystemUI() }

	override fun onWindowFocusChanged(hasFocus: Boolean)
	{
		super.onWindowFocusChanged(hasFocus)
		if(!::viewModel.isInitialized)
			return
		windowHasFocusNow = hasFocus
		syncGameplayInput(if(hasFocus) "window focus gained" else "window focus lost")
		StreamBackground.log("focus: stream window " + (if(hasFocus) "GAINED" else "LOST") + " the input focus on display " + displayId() + " (" + displaysSummary() + "); likely cause: " + focusCause(hasFocus))
		// NIXANI v31: input routing changes are logged ("Button mapping:") so a dead stick can be traced
		viewModel.input.edgeLog("Button mapping: window focus " + (if(hasFocus) "gained" else "lost") + ", focused view " + (currentFocus?.javaClass?.simpleName ?: "none") +
			", game input " + (if(viewModel.input.gameInputSuppressed) "off (mapping sheet)" else "on"))
		if(hasFocus)
		{
			hideSystemUI()
			if(viewModel.session.state.value !is StreamStateLoginPinRequest &&
				!(isTvDevice && (panelOpen || mappingOpen || lightbarOpen))) binding.surfaceView.requestFocus()
			updatePointerCapture("window focus gained")
			viewModel.input.watchdogReset()
			// the system drops the pointer capture with the focus: take it back now and again shortly after
			scheduleCaptureRequest("focus regained", true)
			restorePipFocus("window focus gained")
			recoverGameplayFocus("window focus gained")
		}
		else
		{
			// nothing may stay held: sticks, triggers, buttons and the D-pad go neutral and a neutral state is sent to the console now
			updatePointerCapture("window focus lost")
			releaseAllControls("window focus lost")
		}
	}

	/** NIXANI v37: which display holds the system's top resumed activity (per-display focus) is logged; helps trace "no focused window" ANRs. */
	override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean)
	{
		super.onTopResumedActivityChanged(isTopResumedActivity)
		topResumed = isTopResumedActivity
		if(::viewModel.isInitialized)
		{
			StreamBackground.log("focus: stream is " + (if(isTopResumedActivity) "now" else "no longer") + " the top resumed activity of display " + displayId() + " (" + displaysSummary() + ")")
			syncGameplayInput(if(isTopResumedActivity) "top-resumed activity gained" else "top-resumed activity lost")
			updatePointerCapture("top-resumed activity changed")
			if(isTopResumedActivity) {
				restorePipFocus("top-resumed activity")
				recoverGameplayFocus("top-resumed activity")
			}
		}
	}

	private var topResumed = true

	private fun audioModeName(): String = when(runCatching { (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode }.getOrDefault(AudioManager.MODE_NORMAL))
	{
		AudioManager.MODE_RINGTONE -> "incoming call ringing"
		AudioManager.MODE_IN_CALL -> "phone call active"
		AudioManager.MODE_IN_COMMUNICATION -> "voice/video call active"
		else -> ""
	}

	/** A phone or voice call is ringing or active (system audio mode), so the call screen may take the focus. */
	private fun callActive(): Boolean =
		if(callMode.startsWith("telephony")) telephonyState != TelephonyManager.CALL_STATE_IDLE else audioModeName().isNotEmpty()

	private fun callDescription(): String =
		if(callMode.startsWith("telephony"))
			(if(telephonyState == TelephonyManager.CALL_STATE_RINGING) "incoming call ringing" else if(telephonyState == TelephonyManager.CALL_STATE_OFFHOOK) "phone call active" else "")
		else audioModeName()

	// ---- NIXANI v37: auto-pause (phone call, controller disconnected) ----

	private val autoPauseLogic = AutoPauseLogic()
	private var autoPauseInfo by mutableStateOf<StreamAutoPauseInfo?>(null)
	@Volatile private var telephonyState = TelephonyManager.CALL_STATE_IDLE
	private var callMode = ""
	private var telephonyCallback: Any? = null
	private var phoneListener: Any? = null
	private var inputListenerOn = false

	private val phonePermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
		StreamBackground.log("auto-pause: Phone permission " + (if(granted) "granted: call state comes from the telephony service" else "denied: only the audio mode is used to see calls"))
		stopCallDetection()
		callMode = ""
		startCallDetection()
	}

	/** Which source sees phone calls: the telephony service when the Phone permission is granted, otherwise the audio mode (ringtone / in call / in communication). */
	@Suppress("DEPRECATION")
	private fun startCallDetection()
	{
		if(callMode.isNotEmpty())
			return
		if(checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED)
		{
			val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
			try
			{
				if(tm == null)
					throw IllegalStateException("no telephony service")
				if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
				{
					val cb = object: TelephonyCallback(), TelephonyCallback.CallStateListener {
						override fun onCallStateChanged(state: Int) { telephonyState = state }
					}
					tm.registerTelephonyCallback(mainExecutor, cb)
					telephonyCallback = cb
					callMode = "telephony (TelephonyCallback.CallStateListener)"
				}
				else
				{
					val l = object: PhoneStateListener() {
						override fun onCallStateChanged(state: Int, phoneNumber: String?) { telephonyState = state }
					}
					tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
					phoneListener = l
					callMode = "telephony (PhoneStateListener)"
				}
			}
			catch(e: Throwable)
			{
				callMode = "audio mode (telephony failed: " + e.javaClass.simpleName + ")"
			}
		}
		else
			callMode = "audio mode (Phone permission not granted)"
		StreamBackground.log("auto-pause: call detection = " + callMode + "; auto-pause " + (if(viewModel.preferences.autoPause) "on" else "off") +
			", pause game with Options " + (if(viewModel.preferences.pauseWithOptions) "on" else "off"))
	}

	@Suppress("DEPRECATION")
	private fun stopCallDetection()
	{
		runCatching {
			val tm = getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
			if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
				(telephonyCallback as? TelephonyCallback)?.let { tm?.unregisterTelephonyCallback(it) }
			else
				(phoneListener as? PhoneStateListener)?.let { tm?.listen(it, PhoneStateListener.LISTEN_NONE) }
		}
		telephonyCallback = null
		phoneListener = null
		telephonyState = TelephonyManager.CALL_STATE_IDLE
	}

	private val inputDeviceListener = object: InputManager.InputDeviceListener {
		override fun onInputDeviceAdded(deviceId: Int)
		{
			val d = InputDevice.getDevice(deviceId)
			StreamBackground.log("auto-pause: input device added: id " + deviceId + " " + (d?.name ?: "?") + " (sources 0x" + Integer.toHexString(d?.sources ?: 0) + ")")
			if(d != null && viewModel.session.state.value === StreamStateConnected) {
				viewModel.input.onControllerDeviceAvailable(d, "device added")
				restorePipFocus("controller added")
				updateMonitor()
				recoverGameplayFocus("controller added")
			}
		}
		override fun onInputDeviceRemoved(deviceId: Int)
		{
			val active = deviceId == viewModel.input.activeDeviceId
			StreamBackground.log("auto-pause: input device removed: id " + deviceId + (if(active) " (the active controller; pauses after 1 s unless it comes back)" else ""))
			if(active) {
				if(viewModel.session.state.value === StreamStateConnected) viewModel.input.onControllerDeviceRemoved(deviceId)
				uiVisibilityHandler.postDelayed({ autoPauseTick() }, AutoPauseLogic.DEBOUNCE_MS + 50)
			}
		}
		override fun onInputDeviceChanged(deviceId: Int) {
			if(viewModel.session.state.value !== StreamStateConnected) return
			InputDevice.getDevice(deviceId)?.let { viewModel.input.onControllerDeviceAvailable(it, "device changed") }
			updateMonitor()
			restorePipFocus("controller changed")
			recoverGameplayFocus("controller changed")
		}
	}

	private fun startAutoPauseSources()
	{
		startCallDetection()
		startAudioDeviceWatch()
		if(!inputListenerOn)
		{
			inputListenerOn = true
			runCatching { (getSystemService(Context.INPUT_SERVICE) as InputManager).registerInputDeviceListener(inputDeviceListener, uiVisibilityHandler) }
		}
		viewModel.input.onControllerButton = { uiVisibilityHandler.post { autoPauseButton() } }
		if(viewModel.preferences.autoPause && !viewModel.preferences.autoPausePermissionAsked &&
			checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED)
		{
			viewModel.preferences.autoPausePermissionAsked = true
			StreamBackground.log("auto-pause: asking for the Phone permission (to see calls)")
			phonePermissionLauncher.launch(Manifest.permission.READ_PHONE_STATE)
		}
	}

	// NIXANI v38: audio route changes (a call, a headset) can disconnect the audio output; the output is checked after every change
	private var audioDeviceCallback: AudioDeviceCallback? = null

	private fun startAudioDeviceWatch()
	{
		if(audioDeviceCallback != null)
		{
			registerHeadsetPlugWatch()
			return
		}
		val cb = object: AudioDeviceCallback() {
			override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) { audioDevicesChanged("added " + addedDevices.size) }
			override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) { audioDevicesChanged("removed " + removedDevices.size) }
		}
		audioDeviceCallback = cb
		runCatching { (getSystemService(Context.AUDIO_SERVICE) as AudioManager).registerAudioDeviceCallback(cb, uiVisibilityHandler) }
		registerHeadsetPlugWatch()
	}

	private fun audioDevicesChanged(what: String)
	{
		if(!::viewModel.isInitialized || !sessionActive)
			return
		StreamBackground.log("audio: audio devices changed (" + what + "): checking the audio output")
		viewModel.session.checkAudioOutput("audio devices changed")
		viewModel.session.syncAudioAfterResume("audio devices changed")
		uiVisibilityHandler.postDelayed({
			viewModel.session.checkAudioOutput("audio devices changed, 2 s later")
			viewModel.session.syncAudioAfterResume("audio devices changed, 2 s later")
		}, 2000)
	}

	private fun registerHeadsetPlugWatch()
	{
		if(headsetPlugReceiver != null)
			return
		val receiver = object: BroadcastReceiver() {
			override fun onReceive(context: Context?, intent: Intent?)
			{
				if(intent?.action == Intent.ACTION_HEADSET_PLUG)
					audioDevicesChanged("headset plug " + intent.getIntExtra("state", -1))
			}
		}
		headsetPlugReceiver = receiver
		runCatching {
			val filter = IntentFilter(Intent.ACTION_HEADSET_PLUG)
			if(Build.VERSION.SDK_INT >= 33)
				registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
			else
				registerReceiver(receiver, filter)
		}
	}

	private fun unregisterHeadsetPlugWatch()
	{
		headsetPlugReceiver?.let { runCatching { unregisterReceiver(it) } }
		headsetPlugReceiver = null
	}

	private fun stopAutoPauseSources()
	{
		audioDeviceCallback?.let { cb -> runCatching { (getSystemService(Context.AUDIO_SERVICE) as AudioManager).unregisterAudioDeviceCallback(cb) } }
		audioDeviceCallback = null
		unregisterHeadsetPlugWatch()
		stopCallDetection()
		callMode = ""
		if(inputListenerOn)
		{
			inputListenerOn = false
			runCatching { (getSystemService(Context.INPUT_SERVICE) as InputManager).unregisterInputDeviceListener(inputDeviceListener) }
		}
		runCatching { PsnHolepunch.setAudioMuted(false) }
	}

	/** Evaluated about every 500 ms (also while this screen is paused or in picture-in-picture) and when the active controller is removed. */
	private fun autoPauseTick()
	{
		if(!::viewModel.isInitialized || isFinishing)
			return
		val connected = viewModel.session.state.value === StreamStateConnected
		val ev = autoPauseLogic.update(SystemClock.elapsedRealtime(), callActive(), viewModel.input.controllerPresent(), viewModel.preferences.autoPause && connected)
		when(ev)
		{
			AutoPauseLogic.Event.PAUSED -> enterAutoPause()
			AutoPauseLogic.Event.REASON_CHANGED -> { updateAutoPauseUi(); StreamBackground.log("auto-pause: still paused, reason now: " + autoPauseReasonText()) }
			AutoPauseLogic.Event.CLEARED ->
			{
				// NIXANI v38: the call is over: unmute and check the audio output now, without waiting for the button press
				runCatching { PsnHolepunch.setAudioMuted(false) }
				viewModel.session.checkAudioOutput("auto-pause cause ended")
				uiVisibilityHandler.postDelayed({ viewModel.session.checkAudioOutput("auto-pause cause ended, 2 s later") }, 2000)
				updateAutoPauseUi()
				StreamBackground.log("auto-pause: " + autoPauseReasonText() + " is over, waiting for a button press to resume")
			}
			AutoPauseLogic.Event.RESUMED -> exitAutoPause("auto-pause switched off")
			AutoPauseLogic.Event.NONE -> {}
		}
	}

	private fun autoPauseReasonText() = when(autoPauseLogic.reason) { AutoPauseLogic.Reason.CALL -> "phone call (" + callDescription().ifEmpty { "call" } + ", " + callMode + ")"
		AutoPauseLogic.Reason.CONTROLLER -> "controller disconnected"; null -> "no cause" }

	private fun updateAutoPauseUi()
	{
		val reason = autoPauseLogic.reason
		val ready = autoPauseLogic.waiting
		autoPauseInfo = if(!autoPauseLogic.paused) null else StreamAutoPauseInfo(
			reasonRes = if(reason == AutoPauseLogic.Reason.CALL) R.string.auto_pause_reason_call else R.string.auto_pause_reason_controller,
			hintRes = if(ready) R.string.auto_pause_hint_ready else if(reason == AutoPauseLogic.Reason.CALL) R.string.auto_pause_hint_call else R.string.auto_pause_hint_controller,
			onResume = { if(autoPauseLogic.forceResume()) exitAutoPause("Resume pressed on the Paused screen") })
	}

	private fun enterAutoPause()
	{
		val tap = viewModel.preferences.pauseWithOptions
		val why = autoPauseReasonText()
		viewModel.input.setAutoPaused(true, tap, why)
		runCatching { PsnHolepunch.setAudioMuted(true) }
		updateAutoPauseUi()
		StreamBackground.log("auto-pause: PAUSED, reason: " + why + "; neutral state sent, audio muted, Paused screen shown, " +
			(if(tap) "OPTIONS tapped once (100 ms) so the game pauses" else "OPTIONS not tapped (setting off)") + "; the connection stays up")
	}

	private fun exitAutoPause(why: String)
	{
		viewModel.input.setAutoPaused(false, false, why)
		if(viewModel.session.state.value === StreamStateConnected && (resumedNow || pipHid))
			viewModel.input.armControllerStartup("auto-pause resumed")
		runCatching { PsnHolepunch.setAudioMuted(false) }
		autoPauseInfo = null
		recoverGameplayFocus("auto-pause resumed")
		runCatching { viewModel.session.checkAudioOutput("auto-pause resumed") }
		StreamBackground.log("auto-pause: RESUMED (" + why + "); audio unmuted, OPTIONS not pressed")
	}

	/** A controller button went down. While paused and the cause is gone, it resumes the stream. */
	private fun autoPauseButton()
	{
		if(!autoPauseLogic.paused)
			return
		autoPauseTick()
		if(autoPauseLogic.onButton())
			exitAutoPause("button pressed after the cause ended")
	}

	/** Best guess why the stream window gained or lost the focus, for the "Background:" log. Android does not say. */
	private fun focusCause(gained: Boolean): String
	{
		val parts = ArrayList<String>()
		callDescription().takeIf { it.isNotEmpty() }?.let { parts.add("call: " + it + " [" + callMode + "]") }
		runCatching { if((getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked) parts.add("lock screen") }
		runCatching { if(!(getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) parts.add("screen off") }
		if(inPip) parts.add("picture-in-picture")
		if(isInMultiWindowMode) parts.add("multi-window / DeX window")
		if(!topResumed) parts.add("another app or display is the top resumed activity")
		if(!resumedNow) parts.add("stream screen is paused (another screen on top)")
		if(parts.isEmpty())
			parts.add(if(gained) "the overlay (notification shade, heads-up call or notification, volume panel, dialog) was dismissed or the window was clicked" else "a system overlay (notification shade, heads-up incoming-call or notification banner, volume panel, dialog) or another window took it")
		return parts.joinToString("; ")
	}

	private fun displaysSummary(): String = runCatching {
		val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
		dm.displays.joinToString(", ") { "display " + it.displayId + (if(it.displayId == Display.DEFAULT_DISPLAY) " built-in " else " ") + (if(it.state == Display.STATE_ON) "ON" else "state " + it.state) }
	}.getOrDefault("displays unknown")

	private val displayListener = object: DisplayManager.DisplayListener {
		override fun onDisplayAdded(displayId: Int) {
			StreamBackground.log("focus: display " + displayId + " added (" + displaysSummary() + ")")
			runCatching { updateKeepAwake() }
			runCatching { applyXrPresentation("display added") }
			runCatching { audioDevicesChanged("display added") }
		}
		override fun onDisplayRemoved(displayId: Int) {
			StreamBackground.log("focus: display " + displayId + " removed (" + displaysSummary() + ")")
			runCatching { updateKeepAwake() }
			runCatching { applyXrPresentation("display removed") }
			runCatching { audioDevicesChanged("display removed") }
		}
		override fun onDisplayChanged(displayId: Int)
		{
			val st = runCatching { (getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).getDisplay(displayId)?.state }.getOrNull()
			if(st != lastDisplayStates[displayId])
			{
				lastDisplayStates[displayId] = st
				StreamBackground.log("focus: display " + displayId + " state changed to " + (if(st == Display.STATE_ON) "ON" else "state " + st) + " (" + displaysSummary() + ")")
			}
			runCatching {
				if(!::viewModel.isInitialized || !::binding.isInitialized || isFinishing) return@runCatching
				val wasEnabled = xrGlassesOn
				reloadXrPreferences()
				if(wasEnabled != xrGlassesOn || (xrGlassesOn && xrDisplaySignature() != lastXrDisplaySignature))
					applyXrPresentation("display mode changed")
				else if(xrGlassesOn) updateXrOutputStatus()
			}
		}
	}
	private val lastDisplayStates = HashMap<Int, Int?>()
	private var lastRegainAt = 0L
	private var lastFocusHeldLogAt = 0L

	/**
	 * NIXANI v37: the controller is being used (HID report changes) but the stream window is not getting the events. Repair the local view
	 * only when this activity already owns Android focus; never steal focus from another app.
	 */
	private fun regainFocus(why: String)
	{
		val now = SystemClock.elapsedRealtime()
		if(!resumedNow || inPip || isFinishing || now - lastRegainAt < 3000 ||
			viewModel.session.state.value !== StreamStateConnected || panelOpen || mappingOpen || lightbarOpen || autoPauseInfo != null)
			return
		if(windowHasFocusNow && hasWindowFocus())
		{
			lastRegainAt = now
			if(!viewModel.input.recoveryConservative) startControllerIsolation("input watchdog")
			else recoverGameplayFocus("input watchdog")
			// The window has focus; do not bring its task to the front again.
			if(now - lastFocusHeldLogAt > 10000)
			{
				lastFocusHeldLogAt = now
				StreamBackground.log("focus: not asking for the input focus back (" + why + "): the stream window already has the focus, display " + displayId())
			}
			return
		}
		lastRegainAt = now
		StreamBackground.log("focus: controller waiting for the user to return to the stream (" + why + "); Android retains foreground ownership")
	}

	private val watchdogRunnable = object: Runnable {
		override fun run()
		{
			if(isFinishing || !::viewModel.isInitialized)
				return
			runCatching { autoPauseTick() }
			syncGameplayInput("watchdog")
			controllerRouteState = viewModel.input.inputRoute()
			if(!resumedNow)
			{
				// paused behind another screen, or in picture-in-picture: auto-pause keeps watching while the session lives
				if(callHold && !callActive())
				{
					callHold = false
					viewModel.input.watchdogReset()
					if(!autoPauseLogic.paused)
						releaseAllControls("call ended while paused")
					updateMonitor()
					StreamBackground.log("focus: call ended while the stream screen was paused: HID poller stopped" + (if(autoPauseLogic.paused) "" else ", neutral state sent"))
				}
				else if(callHold)
					runCatching { viewModel.input.watchdogTick() }
				if(sessionActive)
					uiVisibilityHandler.postDelayed(this, 250)
				return
			}
			if(!inPip)
				runCatching {
					edgeMonitor.start() // no-op while running; restart a failed monitor
					viewModel.input.watchdogTick()
					if(!windowHasFocusNow && viewModel.input.hidChangedWithin(1000))
						regainFocus("controller is used while the stream window has no focus")
				}
			uiVisibilityHandler.postDelayed(this, 250)
		}
	}

	private fun hideSystemUI()
	{
		insetsController.hide(WindowInsetsCompat.Type.systemBars())
	}

	private fun reloadXrPreferences()
	{
		if(!::viewModel.isInitialized)
			return
		val prefs = viewModel.preferences
		val names = runCatching {
			(getSystemService(Context.DISPLAY_SERVICE) as DisplayManager).displays
				.filter { it.state != Display.STATE_OFF }.map { it.name }
		}.getOrDefault(emptyList())
		xrGlassesOn = XrGlassesPolicy.enabled(prefs.xrGlassesMode, prefs.xrAutoDetect,
			runCatching { display?.name }.getOrNull(), isTvDevice, names,
			prefs.xrAutoExternal, hasExternalDisplay())
		xrScalePercent = XrGlassesPolicy.effectiveScalePercent(xrGlassesOn, viewModel.preferences.xrScreenScalePercent)
		xrPocketOption = viewModel.preferences.xrPocketBlackout
	}

	private fun hasExternalDisplay(): Boolean = runCatching {
		val dm = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
		dm.displays.any { it.displayId != Display.DEFAULT_DISPLAY && it.state != Display.STATE_OFF }
	}.getOrDefault(false)

	private fun setXrMode(enabled: Boolean) {
		val prefs = viewModel.preferences
		prefs.xrGlassesMode = enabled
		if(!enabled) prefs.xrAutoDetect = false
		applyXrPresentation("XR quick settings")
	}

	private fun xrDisplaySignature(): String = runCatching {
		val d = display ?: return@runCatching "none"
		val m = d.mode
		"${d.displayId}:${m.physicalWidth}x${m.physicalHeight}:" +
			d.supportedModes.sortedBy { it.modeId }.joinToString(",") { "${it.modeId}:${it.refreshRate}" } +
			":${viewModel.preferences.xrRefreshPreference}"
	}.getOrDefault("unknown")

	private fun updateXrOutputStatus() {
		val actual = runCatching { display?.refreshRate }.getOrNull()
		xrOutputStatus = if(actual != null && actual > 0f) "Android output: ${Math.round(actual)} Hz" else "Android output: unknown"
	}

	private fun applyXrRefreshPolicy(force: Boolean) {
		val fps = viewModel.session.connectInfo.videoProfile.maxFPS
		if(xrGlassesOn) {
			val signature = xrDisplaySignature()
			updateXrOutputStatus()
			if(!force && xrRefreshApplied && signature == lastXrDisplaySignature) return
			xrRefreshApplied = true
			lastXrDisplaySignature = signature
			highRefreshChoice = null
			// The stream surface votes for its actual content cadence, not the panel refresh.
			viewModel.session.displayRefreshHint = null
			val choice = runCatching { LatencyDisplay.chooseXr(this, fps, isTvDevice, viewModel.preferences.xrRefreshPreference) }.getOrNull()
			val retain = XrGlassesPolicy.retainTvMode(isTvDevice, viewModel.preferences.xrRefreshPreference,
				runCatching { display?.mode?.modeId }.getOrNull(), choice?.modeId)
			runCatching {
				window.attributes = window.attributes.also {
					it.preferredDisplayModeId = if(retain) 0 else choice?.modeId ?: 0
					it.preferredRefreshRate = if(retain) 0f else choice?.refresh ?: 0f
				}
			}
			runCatching {
				binding.surfaceView.holder.surface?.takeIf { it.isValid }?.setFrameRate(
					fps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
			}
			logStatus("XR output: " + (choice?.description ?: "no compatible mode; Android default") + "; " + xrOutputStatus + if(retain) " (compatible TV mode retained)" else "")
		} else if(xrRefreshApplied) {
			xrRefreshApplied = false
			lastXrDisplaySignature = null
			xrOutputStatus = "Output refresh: unknown"
			val choice = if(viewModel.preferences.lowLatency) runCatching { LatencyDisplay.choose(this, fps) }.getOrNull() else null
			viewModel.session.displayRefreshHint = choice?.refresh
			if(choice != null) applyHighRefresh(choice) else runCatching {
				window.attributes = window.attributes.also { it.preferredDisplayModeId = 0; it.preferredRefreshRate = 0f }
				binding.surfaceView.holder.surface?.takeIf { it.isValid }?.setFrameRate(
					fps.toFloat(), Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
			}
		}
	}

	private fun applyXrPresentation(why: String)
	{
		if(!::viewModel.isInitialized || !::binding.isInitialized)
			return
		reloadXrPreferences()
		applyXrRefreshPolicy(why == "stream screen resumed" || why == "XR quick settings")
		val xrDevice = XrDeviceProfile(this, runCatching { display?.name }.getOrNull() ?: android.os.Build.MODEL)
		val scale = if(xrGlassesOn) xrDevice.sizePercent / 100f else XrGlassesPolicy.scaleFraction(false, viewModel.preferences.xrScreenScalePercent)
		binding.aspectRatioLayout.contentScale = scale
		binding.aspectRatioLayout.translationX = if(xrGlassesOn) xrDevice.offsetX * resources.displayMetrics.density * 4f else 0f
		binding.aspectRatioLayout.translationY = if(xrGlassesOn) xrDevice.offsetY * resources.displayMetrics.density * 4f else 0f
		if(xrGlassesOn)
			binding.aspectRatioLayout.setPadding(xrDevice.safeMarginDp, xrDevice.safeMarginDp, xrDevice.safeMarginDp, xrDevice.safeMarginDp)
		if(XrGlassesPolicy.useTrueBlackBackground(xrGlassesOn))
		{
			binding.mainStreamLayout.setBackgroundColor(XrGlassesPolicy.TRUE_BLACK)
			window.decorView.setBackgroundColor(XrGlassesPolicy.TRUE_BLACK)
		}
		applyDisplayMode(displayMode)
		binding.aspectRatioLayout.post { applyXrSurfaceBuffer() }
		applyXrPocketBlackout(why)
		logStatus("XR glasses: " + (if(xrGlassesOn) "on" else "off") + ", scale " + xrScalePercent + "%, " + why +
			if(!xrGlassesOn && isTvDevice) "; enable XR manually for generic/mirrored output" else "")
	}

	private fun applyXrSurfaceBuffer()
	{
		if(!::binding.isInitialized)
			return
		val layout = binding.aspectRatioLayout
		val holder = binding.surfaceView.holder
		runCatching {
			val mode = display?.mode
            val upscale = if(::viewModel.isInitialized && mode != null)
                viewModel.session.fixedUpscaleSize(mode.physicalWidth, mode.physicalHeight) else null
            // A fixed client render buffer is independent of the view bounds/fit/zoom.
            // Preserve the existing XR buffer policy when no explicit supported FSR size applies.
            val wanted = upscale ?: if(xrGlassesOn && layout.contentScale < 0.999f && layout.lastUnscaledWidth > 0 && layout.lastUnscaledHeight > 0)
                layout.lastUnscaledWidth to layout.lastUnscaledHeight else null
			if(wanted != xrFixedBuffer) {
				if(wanted != null) holder.setFixedSize(wanted.first, wanted.second) else holder.setSizeFromLayout()
				xrFixedBuffer = wanted
			}
		}
	}

	private fun pocketBlackoutWanted(): Boolean =
		XrGlassesPolicy.pocketBlackoutActive(xrPocketOption, isTvDevice, xrGlassesOn, displayId() != Display.DEFAULT_DISPLAY || hasExternalDisplay())

	private fun applyXrPocketBlackout(why: String)
	{
		if(!::viewModel.isInitialized || !::binding.isInitialized)
			return
		val wanted = pocketBlackoutWanted() && sessionActive && !isFinishing && !xrPocketWoken
		val dimWindow = XrGlassesPolicy.dimHandheldWindow(wanted, displayId() != Display.DEFAULT_DISPLAY)
		xrPocketVeil = dimWindow
		if(dimWindow)
		{
			window.attributes = window.attributes.also { it.screenBrightness = XrGlassesPolicy.POCKET_BLACKOUT_BRIGHTNESS }
			StreamBackground.log("XR pocket blackout: phone window dimmed (" + why + ")")
		}
		else if(wanted && displayId() != Display.DEFAULT_DISPLAY)
		{
			StreamDim.acquireWakeLock(this)
			StreamBackground.log("XR pocket blackout: stream is on an external display; built-in panel stays dimmed by the wake lock (" + why + ")")
		}
		else if(!ownDimmed)
		{
			window.attributes = window.attributes.also { it.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
		}
	}

	private fun wakeXrPocketBlackout(why: String)
	{
		xrPocketWoken = true
		restoreXrPocketBlackout(why)
	}

	private fun restoreXrPocketBlackout(why: String)
	{
		if(!XrGlassesPolicy.restorePocketBlackout(
				exiting = why.contains("closed") || why.contains("ended") || why.contains("destroy"),
				pausing = why.contains("paused"),
				doubleTap = why.contains("double-tap")))
		{
			if(!pocketBlackoutWanted())
			{
				xrPocketVeil = false
				if(!ownDimmed && ::binding.isInitialized)
					window.attributes = window.attributes.also { it.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
			}
			return
		}
		xrPocketVeil = false
		if(::binding.isInitialized)
			window.attributes = window.attributes.also { it.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
		StreamBackground.log("XR pocket blackout: brightness restored (" + why + ")")
	}

	private fun applyDisplayMode(mode: TransformMode)
	{
		displayMode = mode
        streamPrefs.edit().putString("picture", mode.name).apply()
		val videoProfile = viewModel.session.connectInfo.videoProfile
		binding.aspectRatioLayout.aspectRatio = videoProfile.width.toFloat() / videoProfile.height.toFloat()
		val native = XrGlassesPolicy.preferNative16x9(isTvDevice, xrGlassesOn, displayId() != Display.DEFAULT_DISPLAY || hasExternalDisplay())
		binding.aspectRatioLayout.mode = if(native) TransformMode.FIT else mode
	}

	/** La opacidad se aplica a las vistas de los controles táctiles (View), sin tocar su lógica de toques. */
	private fun applyControlsOpacity()
	{
		val alpha = controlsOpacity / 100f
		supportFragmentManager.fragments.filterIsInstance<TouchControlsFragment>().forEach { it.view?.alpha = alpha }
	}

	private fun isTvRemoteNavigation(event: KeyEvent) = isTvDevice &&
		SystemInput.isTvRemoteNavigation(event.keyCode, event.source, event.device?.sources ?: 0)

	private fun isLocalSystemKey(event: KeyEvent) = SystemInput.isVolumeKey(event.keyCode) || isTvRemoteNavigation(event)

	/**
	 * NIXANI v37: while the stream window has the focus every controller key is consumed here (mapped keys go to the console, the others
	 * are swallowed) so the system never acts on them: B/Back, the PS (MODE) button, Select/Start, the Edge Fn and back buttons.
	 */
	override fun dispatchKeyEvent(event: KeyEvent): Boolean
	{
		if(::viewModel.isInitialized && event.keyCode == KeyEvent.KEYCODE_MUTE &&
            (event.device?.vendorId == 0x054c) && viewModel.session.state.value === StreamStateConnected) {
            if(event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) toggleHardwareMic()
            return true
        }
        // Never forward physical volume keys to the console; Android handles repeats and mute.
		if(SystemInput.isVolumeKey(event.keyCode) || !::viewModel.isInitialized)
			return super.dispatchKeyEvent(event)
		if(isTvRemoteNavigation(event))
		{
			// Menu still opens local options. Center/OK opens Options only while the
			// panel is closed, then passes through so Compose can click Mini/Status.
			// Back closes an overlay, then asks for a second press before leaving.
			// PIN and pause dialogs keep their own handling. Gamepads never enter here.
			val gameplay = viewModel.session.state.value === StreamStateConnected && autoPauseInfo == null
			val actionDown = event.action == KeyEvent.ACTION_DOWN
			when(StreamTvRemotePolicy.onBack(true, gameplay, event.keyCode, actionDown, event.repeatCount))
			{
				StreamTvRemotePolicy.Decision.HANDLE_BACK ->
				{
					handleStreamBack()
					return true
				}
				StreamTvRemotePolicy.Decision.CONSUME -> return true
				else -> Unit
			}
			when(StreamTvRemotePolicy.onMenu(true, gameplay, mappingOpen, lightbarOpen, event.keyCode, actionDown, event.repeatCount))
			{
				StreamTvRemotePolicy.Decision.TOGGLE_OPTIONS ->
				{
					panelOpen = !panelOpen
					syncOverlayInput(if(panelOpen) "TV remote opened options" else "TV remote closed options")
					updatePointerCapture(if(panelOpen) "TV remote opened options" else "TV remote closed options")
					if(panelOpen) focusOptionsPanelForTv("TV remote opened options")
					return true
				}
				StreamTvRemotePolicy.Decision.CONSUME -> return true
				else -> Unit
			}
			when(StreamTvRemotePolicy.onConfirmKey(
				true, gameplay, panelOpen, mappingOpen, lightbarOpen,
				event.keyCode, actionDown, event.repeatCount, tvConfirmOpeningHeld))
			{
				StreamTvRemotePolicy.Decision.OPEN_OPTIONS ->
				{
					tvConfirmOpeningHeld = true
					openOptionsFromTvRemote()
					return true
				}
				StreamTvRemotePolicy.Decision.CONSUME ->
				{
					if(event.action == KeyEvent.ACTION_UP)
						tvConfirmOpeningHeld = false
					return true
				}
				else -> Unit
			}
			return super.dispatchKeyEvent(event)
		}
		val controller = viewModel.input.isControllerKey(event)
		if(controller && !ownsGameplayWindow()) {
			syncGameplayInput("key without foreground ownership")
			return super.dispatchKeyEvent(event)
		}
		// In the options panel Cross/A is local OK, Circle/B is local Back.
		// Keep mapping and PIN capture on their existing physical-input paths.
		if(StreamPanelKeys.enabled(controller, panelOpen, mappingOpen, lightbarOpen, autoPauseInfo != null,
			viewModel.session.state.value === StreamStateConnected)) {
			when(StreamPanelKeys.action(event.keyCode)) {
				StreamPanelKeys.Action.CONFIRM -> {
					// Feed Compose a normal confirm key, never a console button.
					val confirm = KeyEvent(event.downTime, event.eventTime, event.action,
						KeyEvent.KEYCODE_DPAD_CENTER, event.repeatCount, event.metaState,
						event.deviceId, event.scanCode, event.flags, event.source)
					super.dispatchKeyEvent(confirm)
                    return true
				}
				StreamPanelKeys.Action.BACK -> {
					if(event.action == KeyEvent.ACTION_UP && !event.isCanceled) handleStreamBack()
					return true
				}
				StreamPanelKeys.Action.PASS -> Unit
			}
		}
		if(controller && (event.keyCode == KeyEvent.KEYCODE_BACK || event.keyCode == KeyEvent.KEYCODE_ESCAPE))
			lastControllerBackAt = SystemClock.elapsedRealtime()
		if(if(controller) com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.observe { viewModel.input.dispatchKeyEvent(event) } else viewModel.input.dispatchKeyEvent(event))
		{
			// Overlay owns the pad: keep the live highlight, and let Compose move focus and open the remap prompt.
			if(controller && overlayCapturesInput())
				return super.dispatchKeyEvent(event)
			return true
		}
		if(controller)
		{
			viewModel.input.logConsumedKey(event)
			if(overlayCapturesInput())
				return super.dispatchKeyEvent(event)
			return true
		}
		return super.dispatchKeyEvent(event)
	}

	private fun overlayCapturesInput() = panelOpen || mappingOpen || lightbarOpen || autoPauseInfo != null || reportActive()

	private var panelStickDirection = KeyEvent.KEYCODE_UNKNOWN

	private fun syncOverlayInput(reason: String)
	{
		panelStickDirection = KeyEvent.KEYCODE_UNKNOWN
		if(!::viewModel.isInitialized) return
		viewModel.input.setGameInputSuppressed(overlayCapturesInput(), reason)
	}

	override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
		(!overlayCapturesInput() && !isLocalSystemKey(event) && ::viewModel.isInitialized && ownsGameplayWindow() && viewModel.input.isControllerKey(event)) || super.onKeyDown(keyCode, event)

	override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
		(!overlayCapturesInput() && !isLocalSystemKey(event) && ::viewModel.isInitialized && ownsGameplayWindow() && viewModel.input.isControllerKey(event)) || super.onKeyUp(keyCode, event)

	private var lastControllerBackAt = 0L
	/** True from the Center/OK DOWN that opened Options until the matching UP, so that UP cannot click Done. */
	private var tvConfirmOpeningHeld = false

	private fun focusOptionsPanelForTv(reason: String) = focusComposeOverlayForTv(reason) { panelOpen }

	private fun focusStreamSheetForTv(reason: String) = focusComposeOverlayForTv(reason) { mappingOpen || lightbarOpen }

	private fun restorePanelAfterSheet(reason: String)
	{
		if(reopenPanelAfterSheet)
		{
			reopenPanelAfterSheet = false
			panelOpen = true
			syncOverlayInput(reason)
			updatePointerCapture(reason)
			focusOptionsPanelForTv(reason)
		}
	}

	private fun focusComposeOverlayForTv(reason: String, stillOpen: () -> Boolean)
	{
		if(!isTvDevice || !::binding.isInitialized)
			return
		binding.composeOverlay.isFocusable = true
		binding.composeOverlay.isFocusableInTouchMode = true
		binding.composeOverlay.post {
			if(!stillOpen() || isFinishing || isDestroyed)
				return@post
			binding.composeOverlay.requestFocus()
			viewModel.input.edgeLog("TV remote: overlay focused ($reason)")
		}
	}

	private fun openOptionsFromTvRemote()
	{
		panelOpen = true
		syncOverlayInput("TV remote opened options")
		updatePointerCapture("TV remote opened options")
		focusOptionsPanelForTv("TV remote opened options")
	}

	private fun handleStreamBack()
	{
		if(!::viewModel.isInitialized)
			return
		val dialog = autoPauseInfo != null || viewModel.session.state.value is StreamStateLoginPinRequest
		when(StreamBackPolicy.onBack(dialog, mappingOpen || lightbarOpen || panelOpen, tvBackArmedAt, SystemClock.elapsedRealtime()))
		{
			StreamBackPolicy.Result.DEFER -> Unit
			StreamBackPolicy.Result.CLOSE_OVERLAY ->
			{
				tvBackArmedAt = 0L
				when
				{
					mappingOpen -> { mappingOpen = false; restorePanelAfterSheet("TV remote closed mapping"); syncOverlayInput("TV remote closed mapping") }
					lightbarOpen -> { lightbarOpen = false; restorePanelAfterSheet("TV remote closed lightbar"); syncOverlayInput("TV remote closed lightbar") }
					panelOpen ->
					{
						if(com.hdrdualcontroller.app.ui.stream.StreamOptionsNav.stepBack())
							return
						panelOpen = false
						syncOverlayInput("TV remote closed options")
						updatePointerCapture("TV remote closed options")
						binding.surfaceView.post { binding.surfaceView.requestFocus() }
					}
				}
			}
			StreamBackPolicy.Result.ARM ->
			{
				tvBackArmedAt = SystemClock.elapsedRealtime()
				Toast.makeText(this, R.string.stream_back_again, Toast.LENGTH_SHORT).show()
			}
			StreamBackPolicy.Result.EXIT ->
			{
				tvBackArmedAt = 0L
				if(reportActive())
					finish()
				else if(sessionReachedConnected)
				{
					showSessionReport()
					runCatching { viewModel.session.shutdown() }
				}
				else
					finish()
			}
		}
	}

	/** A Back that came from the controller never leaves the stream screen (it is consumed in dispatchKeyEvent; this guards the other routes). */
	private val backGuard = object: OnBackPressedCallback(true) {
		override fun handleOnBackPressed()
		{
			if(SystemClock.elapsedRealtime() - lastControllerBackAt < 600)
			{
				StreamBackground.log("input: Back from the controller ignored (the controller never closes the stream screen)")
				return
			}
			// System Back on TV remotes and phones asks for a second press before leaving a live stream.
			if(::viewModel.isInitialized && viewModel.session.state.value === StreamStateConnected && autoPauseInfo == null)
			{
				handleStreamBack()
				return
			}
			isEnabled = false
			onBackPressedDispatcher.onBackPressed()
			isEnabled = true
		}
	}
	/**
	 * NIXANI v31: stick, trigger and D-pad (hat) events of the controller are taken here, before the view hierarchy. Android hands joystick
	 * events to the FOCUSED view first; once the Compose overlay (the mapping sheet, the options panel) had the focus it swallowed
	 * them (they arrive as a pointer MOVE at about (0,0)) and the activity's fallback below never ran: buttons (dispatchKeyEvent) kept
	 * working while movement was dead. Touch and touchpad events are not joystick class and are untouched.
	 */
	private var unbufferedJoystick = false
	private var unbufferedFocus: android.view.View? = null
	private fun updateJoystickDelivery() {
		if(!::binding.isInitialized || !::viewModel.isInitialized || !binding.surfaceView.isAttachedToWindow) return
		val requested = viewModel.preferences.controllerProcessingHz
		val want = viewModel.preferences.controllerUnbufferedDispatch && ownsGameplayWindow() && viewModel.session.state.value === StreamStateConnected &&
			!panelOpen && !mappingOpen && !lightbarOpen && autoPauseInfo == null &&
			!viewModel.input.gameInputSuppressed && !viewModel.input.autoPaused &&
			viewModel.input.fasterDeliveryAllowed
		val focus = if(want) currentFocus else null
        if(want == unbufferedJoystick && focus === unbufferedFocus) return
        unbufferedFocus?.let { if(it !== binding.surfaceView && it !== window.decorView) com.hdrdualcontroller.app.dualsense.UnbufferedJoystickDispatch.clear(it) }
        unbufferedFocus = focus
        if(want) {
            com.hdrdualcontroller.app.dualsense.UnbufferedJoystickDispatch.request(focus)
			com.hdrdualcontroller.app.dualsense.UnbufferedJoystickDispatch.request(binding.surfaceView)
			com.hdrdualcontroller.app.dualsense.UnbufferedJoystickDispatch.request(window.decorView)
		} else {
			com.hdrdualcontroller.app.dualsense.UnbufferedJoystickDispatch.clear(binding.surfaceView)
			com.hdrdualcontroller.app.dualsense.UnbufferedJoystickDispatch.clear(window.decorView)
		}
		unbufferedJoystick = want
		viewModel.input.edgeLog("Controller: unbuffered Android joystick dispatch requested=" + want +
			" processingCeilingHz=" + requested + "; default ON, grant not exposed by Android; not hardware polling")
	}
	private val controllerTiming = com.hdrdualcontroller.app.dualsense.liveControllerTiming
	private var timingDeviceId: Int? = null
    private var lastRttSpikeLog = 0L

	// Observe Android joystick samples only; these are not raw HID reports.
	override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
		if(!::viewModel.isInitialized) return super.dispatchGenericMotionEvent(event)
		if(event.isFromSource(InputDevice.SOURCE_JOYSTICK)) updateJoystickDelivery()
		if(event.isFromSource(InputDevice.SOURCE_JOYSTICK) && !ownsGameplayWindow()) {
			syncGameplayInput("motion without foreground ownership")
			return super.dispatchGenericMotionEvent(event)
		}
		val device = event.device
		if(viewModel.input.windowInputActive && device != null &&
			event.isFromSource(InputDevice.SOURCE_JOYSTICK) && event.actionMasked == MotionEvent.ACTION_MOVE) {
			if(timingDeviceId != device.id) {
				controllerTiming.reset()
				timingDeviceId = device.id
			}
			com.hdrdualcontroller.app.dualsense.ControllerMotionTiming.record(controllerTiming, event)
            com.hdrdualcontroller.app.dualsense.AndroidInputRateDiagnostics.record(event, streaming = true)
		}
		if(event.isFromSource(InputDevice.SOURCE_JOYSTICK) && ownsGameplayWindow() &&
			viewModel.session.state.value === StreamStateConnected && !panelOpen && !mappingOpen && !lightbarOpen && autoPauseInfo == null) {
			com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.observe { viewModel.input.onGenericMotionEvent(event) }
			return true
		}
		val handled = (if(event.isFromSource(InputDevice.SOURCE_JOYSTICK)) com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.observe { viewModel.input.onGenericMotionEvent(event) } else viewModel.input.onGenericMotionEvent(event))
		if(overlayCapturesInput() && event.isFromSource(InputDevice.SOURCE_JOYSTICK)) {
			if(ownsGameplayWindow() && event.actionMasked == MotionEvent.ACTION_MOVE &&
				StreamPanelKeys.enabled(true, panelOpen, mappingOpen, lightbarOpen, autoPauseInfo != null,
					viewModel.session.state.value === StreamStateConnected)) {
				val hat = StreamPanelKeys.stickDirection(event.getAxisValue(MotionEvent.AXIS_HAT_X), event.getAxisValue(MotionEvent.AXIS_HAT_Y))
                val direction = if(hat != KeyEvent.KEYCODE_UNKNOWN) hat else StreamPanelKeys.stickDirection(event.getAxisValue(MotionEvent.AXIS_X), event.getAxisValue(MotionEvent.AXIS_Y))
				if(direction != panelStickDirection) {
					panelStickDirection = direction
					if(direction != KeyEvent.KEYCODE_UNKNOWN) {
						val time = event.eventTime
						super.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_DOWN, direction, 0))
						super.dispatchKeyEvent(KeyEvent(time, time, KeyEvent.ACTION_UP, direction, 0))
					}
				}
			}
			return true
		}
		return handled || super.dispatchGenericMotionEvent(event)
	}
	override fun onGenericMotionEvent(event: MotionEvent) =
		(::viewModel.isInitialized && ownsGameplayWindow() && viewModel.input.onGenericMotionEvent(event)) || super.onGenericMotionEvent(event)

	private fun handleFnShortcut(action: com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action)
	{
		when(action)
		{
			com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action.OVERLAY -> {
                if(viewModel.session.state.value !== StreamStateConnected || autoPauseInfo != null || !ownsGameplayWindow() || mappingOpen || lightbarOpen) return
				panelOpen = !panelOpen
				syncOverlayInput("controller toggled options")
				updatePointerCapture("controller toggled options")
				if(panelOpen) focusOptionsPanelForTv("controller opened options")
				else binding.surfaceView.post { binding.surfaceView.requestFocus() }
			}
			com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action.SESSION_REPORT -> showSessionReport()
			com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action.TOGGLE_OVERLAY_STATS -> statusOverlayOn = !statusOverlayOn
			com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action.BITRATE_UP,
			com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action.BITRATE_DOWN ->
				logStatus("Fn shortcut: bitrate change applies on the next session; live bitrate stays with Auto")
			com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action.NONE -> {}
		}
	}

	private fun showSessionReport()
	{
		if(reportActive() || isFinishing || isDestroyed) return
		val context = applicationContext
		val console = consoleLabel()
		val reportNow = System.currentTimeMillis()
		sessionReportLoading = true
		syncOverlayInput("session report loading")
		focusComposeOverlayForTv("session report loading") { reportActive() }
		sessionReportJob = lifecycleScope.launch {
			val stats = withContext(Dispatchers.IO) {
				val logFile = runCatching { com.hdrdualcontroller.app.common.LogManager(context).files.firstOrNull()?.file }.getOrNull()
				val logText = runCatching { logFile?.takeIf { it.isFile }?.readText() }.getOrNull().orEmpty()
				val rows = runCatching { PerformanceCsv.extract(logText.lineSequence()).toList() }.getOrDefault(emptyList())
				val measuredDuration = SessionReportStats.elapsedDurationMs(rows)
				val started = logFile?.name?.let { SessionReportStats.startedAtFromLogName(it) }
					?: (reportNow - (measuredDuration ?: 0L))
				val liveFreq = runCatching { BitrateAuto.readLink(context).freqMhz }.getOrNull()
				val report = runCatching {
					SessionReportStats.fromCsv(console, started, measuredDuration ?: (reportNow - started).coerceAtLeast(0L), rows, null, null, logText)
				}.getOrElse {
					SessionReportStats.fromCsv(console, started, 0L, emptyList(), null, null)
				}
				if(report.wifiNote == null) report.copy(wifiNote = SessionReportStats.dfsChannelNote(liveFreq)) else report
			}
			if(!isFinishing && !isDestroyed) {
				sessionReport = stats
				sessionReportLoading = false
				syncOverlayInput("session report shown")
				focusComposeOverlayForTv("session report shown") { reportActive() }
			}
		}
	}
}

enum class TransformMode
{
	FIT,
	STRETCH,
	ZOOM
}

