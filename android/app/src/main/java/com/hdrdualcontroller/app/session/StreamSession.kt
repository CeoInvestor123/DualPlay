// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.Handler
import android.util.Base64
import android.os.Looper
import android.util.Log
import android.view.*
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import com.hdrdualcontroller.app.common.LogFile
import com.hdrdualcontroller.app.common.LogManager
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.dualsense.TriggerEffect
import com.hdrdualcontroller.app.dualsense.TriggerEffects
import com.hdrdualcontroller.app.dualsense.ControllerFeedback
import com.hdrdualcontroller.app.dualsense.LightbarController
import com.hdrdualcontroller.app.dualsense.FeedbackIntensity
import com.hdrdualcontroller.app.dualsense.TriggerSettings
import com.hdrdualcontroller.app.lib.*
import com.hdrdualcontroller.app.psn.PsnDiag
import com.hdrdualcontroller.app.stream.BitrateAuto
import com.hdrdualcontroller.app.stream.StreamQualityMonitor
import com.hdrdualcontroller.app.stream.StreamThermalGuard
import com.hdrdualcontroller.app.stream.ManualBitratePolicy
import com.hdrdualcontroller.app.stream.ThermalLevel
import com.hdrdualcontroller.app.stream.ThermalPolicy
import com.hdrdualcontroller.app.stream.ThermalSnapshot
import com.hdrdualcontroller.app.psn.NetworkProfile
import android.net.wifi.WifiManager
import com.hdrdualcontroller.app.psn.PsnRemote
import com.hdrdualcontroller.app.psn.HostDownRetry
import com.hdrdualcontroller.app.psn.PsnCrashCleanup

sealed class StreamState
object StreamStateIdle: StreamState()
object StreamStateConnecting: StreamState()
object StreamStateConnected: StreamState()
data class StreamStateCreateError(val error: CreateError): StreamState()
data class StreamStateQuit(val reason: QuitReason, val reasonString: String?): StreamState()
// Each console request is a separate attempt, even consecutive incorrect PIN replies.
class StreamStateLoginPinRequest(val pinIncorrect: Boolean): StreamState()
/** NIXANI: the PSN (away-from-home) connection steps failed before the stream session started. */
data class StreamStatePsnError(val message: String): StreamState()

private const val TEARDOWN_RETRY_MS = 250L
private val streamOwnership = StreamOwnership()

class StreamSession(val context: Context, connectInfo: ConnectInfo, val logManager: LogManager, val logVerbose: Boolean, val input: StreamInput)
{
    @Volatile var connectInfo: ConnectInfo = connectInfo
        private set
    private val adaptivePreferences by lazy { Preferences(context) }
    // Snapshot the Adaptive floor when opening a new Away session. Local never consults it.
    private val adaptiveFloorAtLaunch = if(connectInfo.psnDuid != null && connectInfo.ps5 &&
        adaptivePreferences.bitrateAdaptive) adaptivePreferences.adaptiveAwayResolutionFloor else 540
    private val awayCeilingAtLaunch = connectInfo.videoProfile.height
    private val awayLadder = com.hdrdualcontroller.app.stream.AwayResolutionLadder(
        awayCeilingAtLaunch, connectInfo.videoProfile.bitrate, adaptiveFloorAtLaunch)
    // Use existing Away PS5 Auto/Adaptive launch and teardown; never replace a live native session.
    fun adaptiveAwayEnabled(): Boolean = autoAway && connectInfo.psnDuid != null && connectInfo.ps5 &&
        !connectInfo.autoRegist && (adaptivePreferences.let { it.bitrate == null || it.bitrateAdaptive })
    private val awayRetry = com.hdrdualcontroller.app.stream.AwayRetryWindow()
    private var lastAwayRate: Double? = null
    private var lastAwaySampleMs = 0L
    private val retryAway = Runnable { if(awayRetry.active) resume() }
    private fun reconnectAway(reason: String, request: com.hdrdualcontroller.app.stream.AwayResolutionLadder.Request?, begin: Boolean): Boolean {
        if(!adaptiveAwayEnabled()) return false
        val now = android.os.SystemClock.elapsedRealtime()
        if(begin) awayRetry.begin(now)
        if(!awayRetry.canRetry(now)) { awayRetry.clear(); return false }
        val line = "Away recovery: " + reason + "; " + (request?.let { "${it.height}p / ${it.kbps} kbps" } ?: "retry current profile") + "; retry budget 30 s after teardown"
        backgroundLog(line)
        PsnDiag.log(line)
        _state.value = StreamStateConnecting
        shutdown(preserveAwayRetry = true)
        if(request != null) {
            val old = connectInfo.videoProfile
            connectInfo = connectInfo.copy(videoProfile = old.copy(width = request.height * 16 / 9,
                height = request.height, bitrate = request.kbps))
        }
        lastAwayRate = null
        lastAwaySampleMs = 0L
        connectNote = "Recovering Away connection…"
        _state.value = StreamStateConnecting
        lifecycleHandler.postDelayed(retryAway, 250)
        return true
    }
    fun considerAwayResolution(now: Long, rates: com.hdrdualcontroller.app.stream.StreamRates?, measuredLoss: Boolean, allowed: Boolean): Boolean {
        if(!adaptiveAwayEnabled()) return false
        lastAwayRate = rates?.bitrateKbps
        lastAwaySampleMs = now
        val request = awayLadder.observe(now, connectInfo.videoProfile.height, rates?.bitrateKbps,
            rates?.lossPercent?.takeIf { measuredLoss }, rates?.rttMs, advisoryKbps,
            allowed && _state.value === StreamStateConnected && session != null, connectInfo.videoProfile.bitrate, rates?.lostFps) ?: return false
        val old = connectInfo.videoProfile
        backgroundLog("Away ladder: requested " + old.height + "p -> " + request.height + "p at " + request.kbps +
            " kbps; minimum requested=" + awayLadder.effectiveFloor + "p; " + request.reason + "; delivered=" + rates?.bitrateKbps + " kbps; RTT=" + rates?.rttMs +
            " ms loss=" + rates?.lossPercent + "%; clean reconnect (audio stops only during reconnect)")
        return reconnectAway(request.reason, request, begin = true)
    }

    // DUALPLAY: efectos de gatillo hacia el DualSense (solo si se activó en Ajustes).
	private var triggerFeedback: ControllerFeedback? = null
	private var hapticLogged = false
	private val autoClassKey = BitrateAuto.currentClassKey
	private val autoAway = BitrateAuto.currentAway
	private val autoLaunchLink = BitrateAuto.currentLaunchLink

	// DUALPLAY: micrófono del teléfono -> PS5. La sesión arranca silenciada (la lib manda dos toggle(false) al conectar).
	private var micCapture: MicrophoneCapture? = null
	private var micConnected = false
	var micMuted = true
		private set

	@Volatile var session: Session? = null
		private set
	/** NIXANI: status overlay, called on the session thread once the native session exists. */
	var sessionStartedCallback: (() -> Unit)? = null

	private val _state = MutableLiveData<StreamState>(StreamStateIdle)
	val state: LiveData<StreamState> get() = _state
	private val _rumbleState = MutableLiveData<RumbleEvent>(RumbleEvent(0U, 0U))
	val rumbleState: LiveData<RumbleEvent> get() = _rumbleState
	/** NIXANI: the DualSense feedback router handles PS5 rumble, so the phone should not vibrate as well. */
	val controllerHandlesRumble: Boolean get() = triggerFeedback?.handlesRumble == true
    val controllerFeedbackTransport: String? get() = triggerFeedback?.activeTransport

	// NIXANI: away-from-home (PSN) connection running on a background thread; the generation drops stale results.
	private var psnThread: Thread? = null
	private var psnGeneration = 0

	// NIXANI: Connect timing (Settings > Session Logs): time from pressing play to the stream being connected.
	private var connectStartMs = 0L
	private var connectLogged = false

	private var surfaceTexture: SurfaceTexture? = null
	private var surface: Surface? = null
	private var decoderSurface: Surface? = null
	private var scaler: FsrOutput? = null
	private var outputGeneration = 0L
    private var waitingForLargerOutput = false
	/** After a runtime FSR fallback, stay on direct output for the rest of this session, including Home/resume. */
	private var fsrDirectForSession = false
    // Read once per session. The stream profile and HDR path are never changed by the output selector.
    private val fsrPrefs = context.getSharedPreferences("fsr1", 0)
    private val fsrEnabled = fsrPrefs.getBoolean("enabled", false)
    private val fsrSharp = fsrPrefs.getInt("sharp", 40).coerceIn(0, 100)
    internal val upscaleMode = UpscaleOutputMode.fromValue(fsrPrefs.getString("outputMode", null))

    internal fun fixedUpscaleSize(displayW: Int, displayH: Int): Pair<Int, Int>? {
        val profile = connectInfo.videoProfile
        return upscaleMode.fixedSize(fsrEnabled && !fsrDirectForSession,
            profile.codec.toString().contains("HDR", true), profile.width, profile.height, displayW, displayH)
    }
    private external fun setPacingMode(mode: Int)

    @Volatile var livePacingAvailable = false
        private set
    @Volatile var hapticsMuted = false
        private set

    /** The release policy is atomically read by the existing decoder worker. Codec creation flags are unchanged. */
    fun selectLatencyProfile(profile: com.hdrdualcontroller.app.stream.LatencyProfile): Boolean {
        context.getSharedPreferences("streamTools", 0).edit().putInt("pacing", profile.id).apply()
        val live = _state.value === StreamStateConnected && livePacingAvailable
        if(live) {
            setPacingMode(profile.id)
            backgroundLog("Frame pacing: live " + profile.title + "; decoder and audio queue unchanged")
        } else {
            // The legacy low-latency flag configures MediaCodec at creation; do not change it midstream.
            Preferences(context).lowLatency = true
            backgroundLog("Frame pacing: " + profile.title + " saved for next session")
        }
        return live
    }

    fun setHapticsEnabled(enabled: Boolean) {
        hapticsMuted = !enabled
        triggerFeedback?.setHapticsMuted(!enabled)
    }

    fun requestConsoleSleep(): Boolean =
        _state.value === StreamStateConnected && session?.requestConsoleSleep() == true


    private val thermalGuard = StreamThermalGuard(context, ::onThermalChanged)
    val thermalSnapshot: ThermalSnapshot get() = thermalGuard.snapshot
    private val thermalDevice = StreamThermalGuard.deviceClass(context)

    /** Use the existing asynchronous direct-surface recovery. Never change the saved FSR preference. */
    private fun reduceOptionalProcessing(reason: String) {
        if(fsrDirectForSession || !fsrEnabled) return
        fsrDirectForSession = true
        waitingForLargerOutput = false
        backgroundLog("FSR disabled for this session: $reason; saved setting unchanged")
        val old = scaler ?: return
        val window = surface
        val token = ++outputGeneration
        scaler = null
        if(decoderSurface != null) session?.setSurface(null)
        decoderSurface = null
        fsrTimingLine = ""
        old.close {
            if(token == outputGeneration && window != null && window.isValid && surface === window) {
                decoderSurface = window
                session?.setSurface(window)
                requestKeyframes("direct output after processing protection")
            }
        }
    }

    private fun onThermalChanged(snapshot: ThermalSnapshot) {
        backgroundLog("Thermal: current=${snapshot.label}, peak=${snapshot.peak.name.lowercase()}, Auto budget=${ThermalPolicy.capKbps(snapshot.peak, thermalDevice)} kbps")
        if(ManualBitratePolicy.mustStop(connectInfo.videoProfile.bitrate, snapshot)) {
            // No console sleep. Experimental high rates need a stricter fallback than normal streams.
            val reason = if(ThermalPolicy.stopStream(snapshot.current)) "Device thermal status is critical"
                else "High bitrate requires reliable thermal monitoring and safe thermal status"
            backgroundLog("Thermal: $reason; stopping client stream to protect device")
            reduceOptionalProcessing("thermal protection")
            shutdown()
            _state.value = StreamStatePsnError("$reason. Stream stopped; console remains on. Let the device cool before reconnecting or select a lower bitrate.")
        } else {
            if(ThermalPolicy.bypassFsr(snapshot.current)) reduceOptionalProcessing("Android thermal status ${snapshot.label}")
            if(snapshot.current == ThermalLevel.SEVERE)
                android.widget.Toast.makeText(context.applicationContext, "Device thermal throttling: optional processing reduced. Cool device before continuing.", android.widget.Toast.LENGTH_LONG).show()
        }
    }

	private fun routeWindow(window: Surface, w: Int, h: Int, retry: Boolean = false) {
		waitingForLargerOutput = false
        val token = ++outputGeneration
		val old = scaler
		scaler = null
		decoderSurface = null
		if (old != null) {
			session?.setSurface(null)
			old.close()
		}
		fun current() = token == outputGeneration && window.isValid
		fun attach(output: Surface) {
			if (!current()) return
			decoderSurface = output
			session?.setSurface(output)
		}
		val profile = connectInfo.videoProfile
		val hdr = profile.codec.toString().contains("HDR", true)
		val x = profile.width.toInt()
		val y = profile.height.toInt()
		val sharp = fsrSharp
		if (!FsrSessionPolicy.useFsr(fsrEnabled, fsrDirectForSession, hdr, x, y, w, h, sharp)) {
			waitingForLargerOutput = !fsrDirectForSession && fsrEnabled &&
				x > 0 && y > 0 && !hdr && (w < x || h < y)
			if (fsrDirectForSession)
				backgroundLog("FSR staying on direct output for the rest of this session")
			else if (fsrEnabled)
				backgroundLog("FSR direct fallback: codec=${profile.codec} input=${x}x$y output=${w}x$h")
			attach(window)
			return
		}
		backgroundLog("FSR requested client output=${upscaleMode.label}; input=${x}x$y actual surface=${w}x$h sharpening=$sharp")
		val amlogic32 = FsrDevicePolicy.amlogic32(android.os.Build.SUPPORTED_64_BIT_ABIS, android.os.Build.HARDWARE, android.os.Build.BOARD, android.os.Build.MANUFACTURER)
        scaler = FsrOutput(context, window, x, y, profile.maxFPS.toInt().coerceIn(1, 120),
			sharp, amlogic32, ::backgroundLog, { ready ->
                attach(ready)
                if (retry && current()) requestKeyframes("FSR resize ready")
            }, fallback = { reason ->
			if (token == outputGeneration) {
				fsrDirectForSession = true
				backgroundLog("FSR direct fallback: " + reason + "; decoder will be recreated and primed with the cached codec config")
				if (decoderSurface != null) session?.setSurface(null)
				decoderSurface = null
				val failed = scaler
				scaler = null
				failed?.close {
					if (current()) {
						attach(window)
						requestKeyframes("direct output after FSR fallback")
					}
				}
			}
		}, timing = { line -> fsrTimingLine = line },
            explicitSize = if(upscaleMode == UpscaleOutputMode.DISPLAY) null else upscaleMode.width to upscaleMode.height).also { it.start(w, h) }
	}

	// Native feedback sender already handles periodic keepalive and history packets.
	// Only suppress exact duplicate JNI submissions within the same native session.
	private val inputSubmitLock = Any()
	private var lastSubmittedSession: Session? = null
	private var lastSubmittedState: ControllerState? = null
	private var inputSubmissions = 0L
	private var recoverySubmissionPending = false
	private val lastSlowInputLogAt = java.util.concurrent.atomic.AtomicLong(0)
    private fun submitInput(state: ControllerState) {
        val entered = android.os.SystemClock.elapsedRealtimeNanos()
        val sourceAge = com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.sourceAgeUs()
        var lockWait = 0L
        var jniUs = 0L
        synchronized(inputSubmitLock) {
        lockWait = (android.os.SystemClock.elapsedRealtimeNanos() - entered) / 1000

		val active = session ?: return@synchronized
		if(lastSubmittedSession !== active || lastSubmittedState != state) {
			val jniStart = android.os.SystemClock.elapsedRealtimeNanos()
            active.setControllerState(state, com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.sourceAgeUs())
            jniUs = (android.os.SystemClock.elapsedRealtimeNanos() - jniStart) / 1000
            if(lastSubmittedSession !== active) {
                com.hdrdualcontroller.app.dualsense.ControllerSubmissionRate.reset()
                com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.reset()
            }
            com.hdrdualcontroller.app.dualsense.ControllerSubmissionRate.record(android.os.SystemClock.uptimeMillis())
            com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.submitted()
			inputSubmissions++
			if(recoverySubmissionPending && (state.buttons != 0U || state.l2State != 0.toUByte() || state.r2State != 0.toUByte() ||
				!InputWatchdog.centred(state.leftX.toInt(), state.leftY.toInt(), state.rightX.toInt(), state.rightY.toInt()))) {
				recoverySubmissionPending = false
				active.log(0, "Controller recovery: first active state submitted to JNI; console response not independently verified")
			}
			if(inputSubmissions == 1L) active.log(0, "Controller input: first JNI state submission")
			lastSubmittedSession = active
			lastSubmittedState = state.copy(touches = state.touches.map { it.copy() }.toTypedArray())
		}
	}

        val elapsed = (android.os.SystemClock.elapsedRealtimeNanos() - entered) / 1000
        val now = android.os.SystemClock.elapsedRealtime()
        val previous = lastSlowInputLogAt.get()
        if(jniUs > 0 && (sourceAge >= 12000 || elapsed >= 8000)) {
            if(now - previous >= 1000 && lastSlowInputLogAt.compareAndSet(previous, now))
                lifecycleHandler.post { session?.log(0, "Slow input: event_age_at_submit_us=" + sourceAge +
                    " submit_lock_wait_us=" + lockWait + " jni_state_us=" + jniUs + " total_submit_us=" + elapsed) }
        }
    }

	fun logControllerSubmissionCount() = synchronized(inputSubmitLock) {
		session?.log(0, "Controller input: cumulative JNI submissions=" + inputSubmissions)
	}

	init
	{
		input.controllerStateChangedCallback = { submitInput(it) }
		// NIXANI: "Touch controls:" lines go to the session log once the native session exists.
		input.touchLogSink = { line -> val s = session; if(s == null) false else { s.log(0, line); true } }
	}

	/**
	 * Activa o silencia el micrófono. Mismo orden que el escritorio (gui/src/streamsession.cpp, ToggleMute): la primera vez
	 * se conecta el canal del micrófono y siempre se envía toggle con el estado de mute ACTUAL. Devuelve false si no hay
	 * sesión o no se pudo abrir el micrófono (falta el permiso RECORD_AUDIO u otra app lo tiene).
	 */
	fun setMicrophoneEnabled(enabled: Boolean): Boolean
	{
		val session = session ?: return false
		if(enabled == !micMuted)
			return true
		if(enabled)
		{
			val capture = MicrophoneCapture(Preferences(context).micGainPercent / 100f) { pcm -> this.session?.micFrame(pcm) }
			if(!capture.start(context))
				return false
			micCapture = capture
			if(!micConnected)
			{
				session.micConnect()
				micConnected = true
			}
			session.micToggle(true)
			micMuted = false
		}
		else
		{
			micCapture?.stop()
			micCapture = null
			session.micToggle(false)
			micMuted = true
		}
		triggerFeedback?.setMuteLed(micMuted)
		Log.i("DualPlay", "Micrófono: ${if(micMuted) "silenciado" else "activo"}")
		return true
	}

	// NIXANI: Fast connect keeps Wi-Fi in low-latency mode while streaming (no background scans in the middle of a game)
	private var wifiLock: WifiManager.WifiLock? = null
	private var upnpNetwork: NetworkProfile.Info? = null

	private fun acquireWifiLock(): String
	{
		if(wifiLock != null)
			return "Wi-Fi low-latency lock already held"
		return try
		{
			val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
			val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "nixani:stream")
			lock.setReferenceCounted(false)
			lock.acquire()
			wifiLock = lock
			runCatching {
				val cm = context.applicationContext.getSystemService(android.net.ConnectivityManager::class.java)
				cm.bindProcessToNetwork(cm.activeNetwork)
			}
			"Wi-Fi low-latency lock held"
		}
		catch(e: Exception)
		{
			"Wi-Fi low-latency lock not available (" + e.javaClass.simpleName + ")"
		}
	}

	private fun releaseWifiLock()
	{
		runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
		runCatching {
			context.applicationContext.getSystemService(android.net.ConnectivityManager::class.java).bindProcessToNetwork(null)
		}
		wifiLock = null
	}

	// NIXANI: Auto bitrate: samples the stream every 5 s and stores the outcome for the next session
	@Volatile private var qualityMonitor: StreamQualityMonitor? = null
	val advisoryKbps: Int? get() = qualityMonitor?.advisoryKbps

	// NIXANI: the previous session being stopped, joined and freed off the main thread (see shutdown)
	@Volatile private var teardownThread: Thread? = null
	private val lifecycleHandler = Handler(Looper.getMainLooper())
	private var cancellingPsn = false
	private val resumeAfterTeardown = Runnable { resume() }

	// Called only on the main thread. Keep the process-wide lease until both the
	// native session and any cancelled PSN preparation have actually finished.
	private fun releaseOwnershipIfStopped() {
		if(session == null && psnThread == null && teardownThread == null)
			streamOwnership.release(this)
	}

	/**
	 * Stops everything. Idempotent and exception-safe: every step runs even if an earlier one fails, and a second call finds nothing
	 * left to do. The native session (join + free, which can take seconds on a bad network because the PSN holepunch session is torn
	 * down with it) is stopped on a background thread by default, so closing the app never blocks the main thread; [resume] waits
	 * for actual completion without blocking the UI. The process-wide lease also prevents overlap across activities.
	 */
	@Volatile var connectNote: String? = null
		private set

	fun shutdown(background: Boolean = true, preserveAwayRetry: Boolean = false)
	{
		lifecycleHandler.removeCallbacks(resumeAfterTeardown)
        lifecycleHandler.removeCallbacks(retryAway)
        if(!preserveAwayRetry) awayRetry.clear()
		lifecycleHandler.removeCallbacks(startupIdrWatchdog)
		pictureProgress.reset()
		idrHandler.removeCallbacksAndMessages(null)
		if(!streamOwnership.markStopping(this)) {
			if(!preserveAwayRetry) _state.value = StreamStateIdle
			return
		}
		runCatching { qualityMonitor?.finish() } // NIXANI: Auto bitrate: summary + stored outcome, before the session goes away
		qualityMonitor = null
        thermalGuard.stop()
		if(psnThread != null && !cancellingPsn)
		{
			cancellingPsn = true
			psnGeneration++
			PsnHolepunch.cancel()
		}
		runCatching { micCapture?.stop() }
		micCapture = null
		micConnected = false
		micMuted = true
		val feedback = triggerFeedback
		LightbarController.detach()
		triggerFeedback = null
        if(feedback != null) com.hdrdualcontroller.app.dualsense.HidTransportGate.streamStopped()
		val old = session
		synchronized(inputSubmitLock) {
			session = null // events and UI calls from now on see no session
			lastSubmittedSession = null
			lastSubmittedState = null
			inputSubmissions = 0L
		}
		releaseWifiLock()
		if(feedback != null || old != null)
		{
			val teardown = {
				runCatching { old?.stop() }.onFailure { Log.w("DualPlay", "Stopping the session failed", it) }
				runCatching { feedback?.clearAndClose() }.onFailure { Log.w("DualPlay", "Closing the DualSense feedback failed", it) }
				runCatching { old?.dispose() }.onFailure { Log.w("DualPlay", "Disposing the session failed", it) }
				Unit
			}
			if(background) {
				val worker = Thread({
					try { teardown() }
					finally {
						lifecycleHandler.post {
							teardownThread = null
							releaseOwnershipIfStopped()
                            if(awayRetry.active) {
                                lifecycleHandler.removeCallbacks(retryAway)
                                PsnDiag.log("Away recovery: previous session closed; resuming now")
                                resume()
                            }
						}
					}
				}, "NixaniSessionTeardown")
				teardownThread = worker
				worker.start()
			} else teardown()
		}
		if(connectInfo.psnDuid != null)
		{
			runCatching { NetworkProfile.record(context, upnpNetwork) }
			PsnDiag.log("stream session shut down")
		}
		if(!preserveAwayRetry) _state.value = StreamStateIdle
		releaseOwnershipIfStopped()
		//surfaceTexture?.release()
	}

	fun pause()
	{
		shutdown()
	}

	fun resume()
	{
		lifecycleHandler.removeCallbacks(resumeAfterTeardown)
		if(session != null || (psnThread != null && !cancellingPsn))
            return
        if(ThermalPolicy.stopStream(StreamThermalGuard.readLevel(context))) {
            awayRetry.clear()
            _state.value = StreamStatePsnError("Device thermal status is critical. Let it cool before connecting.")
            return
        }
        when(streamOwnership.acquire(this)) {
			StreamOwnership.Result.WAIT -> {
				// Never discard a still-running teardown after a timeout, and never join it on UI.
				if(_state.value !== StreamStateConnecting) {
					Log.i("DualPlay", "Connect: waiting for previous session teardown")
					_state.value = StreamStateConnecting
				}
				lifecycleHandler.postDelayed(resumeAfterTeardown, TEARDOWN_RETRY_MS)
				return
			}
			StreamOwnership.Result.BUSY -> {
				_state.value = StreamStatePsnError("A stream is already active. Return to the existing stream or end it first.")
				return
			}
			StreamOwnership.Result.ACQUIRED -> Unit
		}
		if(adaptiveAwayEnabled() && awayRetry.active) awayRetry.markAttemptStarted(android.os.SystemClock.elapsedRealtime())
        val thermal = thermalGuard.start()
        if(!ManualBitratePolicy.mayStart(connectInfo.videoProfile.bitrate, thermal)) {
            backgroundLog("Thermal: blocked launch; requested=${connectInfo.videoProfile.bitrate} kbps, status=${thermal.label}")
            shutdown()
            _state.value = StreamStatePsnError("Thermal protection blocked this stream. Select a lower bitrate or let the device cool and reconnect.")
            return
        }
        onThermalChanged(thermal)
        connectStartMs = android.os.SystemClock.elapsedRealtime()
        connectLogged = false
		PsnHolepunch.setFastConnect(Preferences(context).fastConnect)
		livePacingAvailable = Preferences(context).lowLatency
        PsnHolepunch.setLowLatency(livePacingAvailable)
        val pacing = com.hdrdualcontroller.app.stream.LatencyProfile.fromId(context.getSharedPreferences("streamTools", 0).getInt("pacing", 0))
        setPacingMode(pacing.id)
        backgroundLog("Frame pacing: " + pacing.title + ", low latency enabled=" + livePacingAvailable)
		PsnHolepunch.setAudioMuted(false) // NIXANI v37: a new session never starts muted by an old auto-pause
		PsnHolepunch.setAudioVolume(Preferences(context).gameplayVolumePercent)
        PsnHolepunch.setAudioBufferMs(context.getSharedPreferences("first_sin_audio", 0).getInt("buffer_ms", 20))
		// NIXANI: UPnP policy for this network (mobile data / known-absent -> skip, known router -> full wait, else short wait)
		upnpNetwork = null
		PsnHolepunch.setUpnpPolicy(NetworkProfile.POLICY_UNKNOWN)
		if(connectInfo.psnDuid != null && Preferences(context).fastConnect)
		{
			val net = runCatching { NetworkProfile.current(context) }.getOrNull()
			val policy = NetworkProfile.policy(context, net)
			upnpNetwork = net
			PsnHolepunch.setUpnpPolicy(policy)
			PsnDiag.log("Connect: UPnP policy: " + NetworkProfile.describe(policy, net))
		}
		val duid = connectInfo.psnDuid
		if(duid != null)
			resumePsn(duid)
		else
			startSession(0L, null)
	}

	/**
	 * NIXANI: away-from-home play. Gets a fresh PSN token and runs the holepunch steps (10-30 s) off the main thread,
	 * then starts the normal session with the prepared connection.
	 */
	private fun resumePsn(duid: String)
	{
		_state.value = StreamStateConnecting
		connectNote = if(awayRetry.active) "Recovering Away connection…" else null
		val generation = ++psnGeneration
		val main = Handler(Looper.getMainLooper())
		val appContext = context.applicationContext
		// NIXANI: the session log file is created first so the PSN connection steps are recorded in Settings > Session Logs
		// even when the connection fails before the stream starts.
		val logFile = logManager.createNewFile()
		runCatching { logFile.file.appendText("[I] " + java.time.Instant.now() + " Nixani away-from-home connection to console (" + (if(connectInfo.ps5) "PS5" else "PS4") + ")\n") }
		val fast = Preferences(context).fastConnect
		fun timing(text: String)
		{
			PsnDiag.log(text)
			runCatching { logFile.file.appendText("[I] " + java.time.Instant.now() + " " + com.hdrdualcontroller.app.common.LogRedactor.redactSession(text) + "\n") }
		}
		// NIXANI: Fast connect: STUN server lists are fetched (or taken from the cache) while the token and holepunch steps run.
		if(fast)
			Thread({ runCatching { PsnHolepunch.prewarm() } }, "NixaniPSNPrewarm").start()
		psnThread = Thread({
			PsnDiag.init(appContext)
			PsnDiag.log("==== Play over Internet: console=" + (if(connectInfo.ps5) "PS5" else "PS4") + " session log=" + logFile.file.name + " ====")
			val result = runCatching {
				var t = android.os.SystemClock.elapsedRealtime()
				fun phase(name: String) { val n = android.os.SystemClock.elapsedRealtime(); timing("Connect: " + name + " took " + (n - t) + " ms"); t = n }
				PsnRemote.ensureCaBundle(appContext)
				phase("CA file")
				val token = PsnRemote.validToken(appContext)
				phase("PSN token")
				val accountId = PsnRemote.accountIdBytes(appContext)
				PsnDiag.log("PSN account credential available; starting holepunch")
				var hp = 0L
				var last: Exception? = null
				for(attempt in 0..HostDownRetry.delaysMs.size)
				{
					try
					{
						hp = PsnHolepunch.connect(token, duid, connectInfo.ps5, logFile.file.absolutePath)
						last = null
						break
					}
					catch(e: PsnHolepunch.ConnectError)
					{
						last = e
						if(!HostDownRetry.isHostDown(e.stage, e.errorCode.toString()) || attempt == HostDownRetry.delaysMs.size)
							throw e
						PsnDiag.log(HostDownRetry.MESSAGE)
						main.post { if(generation == psnGeneration) connectNote = HostDownRetry.MESSAGE }
						runCatching { PsnCrashCleanup.closeLeftover(appContext) }
						Thread.sleep(HostDownRetry.delaysMs[attempt])
					}
				}
				if(last != null)
					throw last
				phase("PSN holepunch (control connection)")
				Pair(hp, accountId)
			}
			result.exceptionOrNull()?.let {
				PsnDiag.logError("PSN connection failed", it)
				runCatching { logFile.file.appendText("[E] " + java.time.Instant.now() + " PSN connection failed: " + com.hdrdualcontroller.app.common.LogRedactor.redactSession(it.message ?: it.javaClass.simpleName) + "\n") }
			}
			if(result.isSuccess)
				PsnDiag.log("holepunch OK, starting the stream session")
			timing("Connect: PSN preparation total took " + (android.os.SystemClock.elapsedRealtime() - connectStartMs) + " ms (fast connect " + (if(fast) "on" else "off") + ")")
			main.post {
				if(generation != psnGeneration)
				{
					try { result.getOrNull()?.let { PsnHolepunch.free(it.first) } }
					finally {
						psnThread = null
						cancellingPsn = false
						releaseOwnershipIfStopped()
					}
					return@post
				}
				psnThread = null
				result.onSuccess { startSession(it.first, it.second, logFile) }
					.onFailure {
						Log.e("NixaniPSN", "PSN connection failed", it)
						val text = when(it)
						{
							is PsnHolepunch.ConnectError -> "PSN connection failed at '${it.stage}': ${it.errorCode}"
							else -> it.message ?: it.javaClass.simpleName
						}
                        // Retry network/offer/console-join failures only in an already active recovery episode.
                        val retryable = it is PsnHolepunch.ConnectError && listOf("4/6", "5/6", "6/6").any { stage -> it.stage.startsWith(stage) }
                        if(retryable && reconnectAway(text, null, begin = false)) return@post
                        awayRetry.clear()
						releaseOwnershipIfStopped()
						_state.value = StreamStatePsnError(text + "\n\nDetails: Settings > Session Logs")
					}
			}
		}, "NixaniPSNConnect").also { it.start() }
	}

	private fun startSession(holepunchPtr: Long, psnAccountId: ByteArray?, logFile: LogFile? = null)
	{
		try
		{
			// Auto bitrate needs genuine congestion feedback even with Fast Connect off.
			// All bitrate modes report receiver counts, independent of Wi-Fi tuning.
			val tuning = Preferences(context).fastConnect
			val lossMax = 1.0
			PsnHolepunch.setPacketLossMax(lossMax)
			val keyframeOnLoss = Preferences(context).keyframeOnLoss
			PsnHolepunch.setBeta49Recovery(Preferences(context).beta49Recovery)
			PsnHolepunch.setIdrOnLoss(keyframeOnLoss)
			val wifi = runCatching { BitrateAuto.readLink(context) }.getOrNull()?.transport == com.hdrdualcontroller.app.stream.AutoTransport.WIFI
			val localAutoWifi = connectInfo.psnDuid == null && autoClassKey != null && autoLaunchLink?.transport == com.hdrdualcontroller.app.stream.AutoTransport.WIFI
			val wifiNote = if(wifi || tuning || localAutoWifi || Preferences(context).lowLatency) acquireWifiLock() else "Wi-Fi low-latency lock off"
			val inputFirst = com.hdrdualcontroller.app.stream.InputDscpPolicy.enabled(Preferences(context).controllerInputFirst, wifi)
			PsnHolepunch.setInputDscp(inputFirst)
			PsnHolepunch.setLocalFeedbackInterval(Preferences(context).localFeedbackIntervalMs)
			val useTakionV20 = connectInfo.ps5 && !connectInfo.autoRegist
            val activeLog = logFile ?: logManager.createNewFile()
            val traceFile = java.io.File(activeLog.file.parentFile, "hdpcm_" + activeLog.filename)
            val session = Session(connectInfo.copy(enableTakionV20 = useTakionV20), activeLog.file.absolutePath, logVerbose, holepunchPtr, psnAccountId)
			this.session = session // NIXANI: owned from here on, so shutdown() frees it even if a later step fails
            runCatching {
                val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                val source = context.getString(com.hdrdualcontroller.app.R.string.first_sin_build_commit)
                // A 16-character Git prefix survives the log redactor's long-secret rule.
                session.log(0, "First Sin build: version=${packageInfo.versionName}, versionCode=${packageInfo.longVersionCode}, commit=${source.take(16)}, revision=$source")
            }.onFailure { session.log(0, "First Sin build: identity unavailable") }
            session.log(0, "Takion compatibility: PS5 v20 offer=${useTakionV20}; legacy PS5 v12 / PS4 v9 retained; actual version negotiated by console")
			for(line in com.hdrdualcontroller.app.stream.HdrSupport.pendingLog) session.log(0, line)
            com.hdrdualcontroller.app.stream.HdrSupport.pendingLog = emptyList()
            if(adaptiveAwayEnabled()) session.log(0, "Away ladder: launch resolution=" + connectInfo.videoProfile.height +
                "p; minimum requested=" + awayLadder.effectiveFloor + "p; configured floor=" + adaptiveFloorAtLaunch +
                "p; ceiling=" + (if(adaptiveFloorAtLaunch > connectInfo.videoProfile.height) "limited to launch profile" else "original launch profile") +
                "; console actual resolution is independent")
            session.log(0, "HDR: actual launch codec=" + connectInfo.videoProfile.codec + "; HEVC HDR requests PS5 HDR10, not Dolby Vision")
			session.log(0, "Thermal: session start current=${thermalSnapshot.label}, peak=${thermalSnapshot.peak.name.lowercase()}, monitor=${thermalSnapshot.monitored}")
            for(line in BitrateAuto.pendingLog)
				session.log(0, line)
			BitrateAuto.pendingLog = emptyList()
			if(!connectInfo.ps5) // NIXANI v40
			{
				for(line in com.hdrdualcontroller.app.stream.Ps4Caps.pendingLog)
					session.log(0, line)
				com.hdrdualcontroller.app.stream.Ps4Caps.pendingLog = emptyList()
			}
			session.log(0, "Connect: stream tuning: requested " + connectInfo.videoProfile.width + "x" + connectInfo.videoProfile.height + "@" + connectInfo.videoProfile.maxFPS +
				" " + connectInfo.videoProfile.bitrate + " kbps " + connectInfo.videoProfile.codec + ", negotiated launch bitrate " + connectInfo.videoProfile.bitrate +
				" kbps, reported packet loss ceiling " + Math.round(lossMax * 100) + "%, " + wifiNote)
			session.log(0, when {
				!Preferences(context).controllerInputFirst -> "Controller input first on Wi-Fi: off"
				!wifi -> "Controller input first on Wi-Fi: skipped, current link is not Wi-Fi"
				else -> "Controller input first on Wi-Fi: marking control and input packets DSCP EF. Video packets unmarked. The session log records whether the OS accepted the marking. No latency gain is claimed."
			})
			_state.value = StreamStateConnecting
			// events of a session that was already shut down (e.g. its QUIT after reconnect) must not touch the new state
			session.eventCallback = { if(this.session === session) eventCallback(session, it) }
			if(triggerFeedback == null) // NIXANI lightbar: also created (lightbar only) when the DualSense features are off
			{
				com.hdrdualcontroller.app.dualsense.BtInputHealth.reset()
                triggerFeedback = ControllerFeedback(
					context, connectInfo.enableHdHaptics,
					Preferences(context).hdHapticsGainPercent / 100f, Preferences(context).hdHapticsBuffer,
					Preferences(context).hdHapticsSingleBlock,
					Preferences(context).dualsenseFallback, Preferences(context).rumbleEnabled,
					FeedbackIntensity.fromId(Preferences(context).dualsenseIntensity), Preferences(context).dualsenseHapticsBoostPercent / 100f,
					{ Preferences(context).let { TriggerSettings(it.triggerStrengthPercent, it.triggerFollowPs5) } }, { session.log(0, it) }, connectInfo.enableDualSense,
                    privateTraceLog = { line -> traceFile.appendText(line + "\n") })
                com.hdrdualcontroller.app.dualsense.HidTransportGate.streamStarted()
			}
			else if(!connectInfo.enableDualSense)
				session.log(0, "DualSense: adaptive triggers/haptics are off in Settings (PS5 sends classic rumble only)")
				triggerFeedback?.setHapticsMuted(hapticsMuted)
				LightbarController.attach(context, triggerFeedback) { session.log(0, it) }
				triggerFeedback?.setMuteLed(micMuted)
			val startCode = session.start()
			if(!startCode.isSuccess)
				throw CreateError(startCode) // the thread could not start; shutdown() still frees the session (without joining)
			val surface = decoderSurface
			if(surface != null)
				session.setSurface(surface)
			input.onSessionStarted(localImmediate = !autoAway && connectInfo.psnDuid == null)
			sessionStartedCallback?.invoke()
		}
		catch(e: CreateError)
		{
			shutdown()
			_state.value = StreamStateCreateError(e)
		}
		catch(e: Exception)
		{
			// NIXANI: nothing in the start-up may crash the app; the error screen shows the reason and the details go to the log
			Log.e("DualPlay", "Starting the stream session failed", e)
			PsnDiag.logError("Starting the stream session failed", e)
			shutdown()
			_state.value = StreamStatePsnError("Could not start the stream: " + (e.message ?: e.javaClass.simpleName))
		}
	}

	private fun eventCallback(source: Session, event: Event)
	{
		when(event)
		{
			is ConnectedEvent ->
			{
				if(!connectLogged && connectStartMs != 0L)
				{
					connectLogged = true
					session?.log(0, "Connect: total from pressing play to stream connected took " +
						(android.os.SystemClock.elapsedRealtime() - connectStartMs) + " ms (" + (if(connectInfo.psnDuid != null) "PSN" else "local") +
						", fast connect " + (if(Preferences(context).fastConnect) "on" else "off") + ")")
				}
				if(connectInfo.psnDuid != null) PsnDiag.log("stream session connected")
				val connectedSession = source
				Handler(Looper.getMainLooper()).post {
					if(session !== connectedSession) return@post
                    if(awayRetry.active) {
                        connectedSession.log(0, "Away recovery: connected successfully")
                        PsnDiag.log("Away recovery: connected successfully")
                        awayRetry.clear()
                        lifecycleHandler.removeCallbacks(retryAway)
                    }
					_state.value = StreamStateConnected
					if(session === connectedSession) {
						synchronized(inputSubmitLock) { lastSubmittedState = null }
						input.refreshConnectedInput()
						connectedSession.log(0, "Controller input: native feedback connected; current input refreshed")
					}
					if(qualityMonitor == null && session != null)
					{
						val monitor = StreamQualityMonitor(context, connectInfo.videoProfile.bitrate, autoClassKey, autoAway,
							{ line -> runCatching { session?.log(0, line) } }, autoLaunchLink, { session?.getStreamStats() }, { pictureLost() },
                            { link -> session?.updateRttWifiSnapshot(link?.takeIf { it.transport == com.hdrdualcontroller.app.stream.AutoTransport.WIFI }?.let { it.rssi },
                                link?.takeIf { it.transport == com.hdrdualcontroller.app.stream.AutoTransport.WIFI }?.linkMbps,
                                link?.takeIf { it.transport == com.hdrdualcontroller.app.stream.AutoTransport.WIFI }?.freqMhz) },
                            { thermalSnapshot }, { reduceOptionalProcessing("sustained receive and decode pressure; cause unconfirmed") })
						qualityMonitor = monitor
						monitor.start()
					}
					lifecycleHandler.removeCallbacks(startupIdrWatchdog)
					pictureProgress.reset()
                    priorPictureStats = null
					lifecycleHandler.postDelayed(startupIdrWatchdog, 1000)
				}

			}
			is QuitEvent -> {
				val quittingSession = source
				lifecycleHandler.post {
					if(session === quittingSession) {
                        val wasConnected = _state.value === StreamStateConnected
                        if(adaptiveAwayEnabled() && (wasConnected || awayRetry.active) &&
                            com.hdrdualcontroller.app.stream.AwayRetryWindow.transientQuit(event.reason.value, awayRetry.active)) {
                            val now = android.os.SystemClock.elapsedRealtime()
                            val profile = connectInfo.videoProfile
                            val recentRate = lastAwayRate.takeIf { now - lastAwaySampleMs in 0L..2000L }
                            val lowerRequest = if(wasConnected) awayLadder.transportFailure(profile.height, profile.bitrate, recentRate, advisoryKbps) else null
                            if(reconnectAway("native quit ${event.reason}", lowerRequest, begin = wasConnected)) return@post
                        }
						shutdown()
						_state.value = StreamStateQuit(event.reason, event.reasonString)
					}
				}
			}
			is LoginPinRequestEvent -> _state.postValue(
				StreamStateLoginPinRequest(
					event.pinIncorrect
				)
			)
			is RumbleEvent ->
			{
				// NIXANI: classic PS5 rumble also drives the DualSense (it only reached the phone vibrator before).
				triggerFeedback?.onClassicRumble(event.left.toInt(), event.right.toInt())
				_rumbleState.postValue(event)
			}
			is HapticFrameEvent -> triggerFeedback?.let {
                it.onHapticFrame(event.pcm, event.receivedNs)
                event.routed = true
            }
			is HapticRumbleEvent ->
			{
				if(!hapticLogged)
				{
					hapticLogged = true
					Log.i("DualPlay", "Háptica de la PS5 recibida (primer rumble emulado, pesado ${event.left}/65535, ligero ${event.right}/65535)")
				}
				triggerFeedback?.onEmulatedHapticRumble(event.left shr 8, event.right shr 8)
			}
			is DualSenseIntensityEvent -> triggerFeedback?.onPs5Intensity(event.trigger, event.level)
			is LedColorEvent -> LightbarController.onGameColor((event.red shl 16) or (event.green shl 8) or event.blue)
			is AutoRegistEvent -> {} // NIXANI v40: only used by PsnAutoRegister
			is TriggerEffectsEvent -> {
				Log.i("DualPlay", "Efectos de gatillo de la PS5: izq=0x%02x der=0x%02x (feedback ${if(triggerFeedback != null) "activo" else "desactivado"})".format(event.typeLeft, event.typeRight))
				triggerFeedback?.onTriggerEffects(
				TriggerEffects(TriggerEffect(event.typeLeft, event.left), TriggerEffect(event.typeRight, event.right)))
			}
		}
	}

	/** NIXANI: Low latency mode: refresh rate (multiple of the stream fps) to request for the stream surface, or null. */
	var displayRefreshHint: Float? = null
	private var displayRefreshSurface: Surface? = null
	private var lastSurfaceVoteRate: Float? = null
	private var lastSurfaceVoteMode: Int? = null

	/** NIXANI v33: repeat the surface frame-rate vote (some devices drop it when the surface or window changes). */
	fun reapplyDisplayRefreshHint()
	{
		val hint = displayRefreshHint ?: return
		val surface = displayRefreshSurface ?: return
		if(surface.isValid)
			runCatching { surface.setFrameRate(hint, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, Surface.CHANGE_FRAME_RATE_ALWAYS) }
	}

	/**
	 * NIXANI v34: "Background:" lines go to the session log (once the native session exists) and to logcat. [line] has no prefix.
	 */
	/** NIXANI v38: reopens the audio output if it died (phone call, route change). */
	fun checkAudioOutput(why: String)
	{
		runCatching { session?.checkAudioOutput(why) }
	}

	/** After Home/resume, drain a drifted audio queue toward the live target without cutting samples. */
	fun syncAudioAfterResume(why: String)
	{
		runCatching { session?.checkAudioOutput(why) }
		runCatching { session?.syncAudioAfterResume(why) }
	}

	/** Re-probe the existing output route independently of video/session reconnection. */
	fun isolateControllerHaptics() {
		synchronized(inputSubmitLock) { recoverySubmissionPending = true }
		triggerFeedback?.isolateHapticsForInputRecovery()
	}

	fun refreshControllerFeedback(reason: String) {
		triggerFeedback?.refreshOutput(reason)
	}

	fun backgroundLog(line: String)
	{
		Log.i("DualPlay", "Background: " + line)
		session?.log(0, "Background: " + line)
	}

	private var surfaceLost = false
	private var surfaceLostAtMs = 0L
	private var surfaceWidth = 0
	private var surfaceHeight = 0
	private var surfaceAttachment = 0
	private var activeSurfaceAttachment = 0
	private var pictureRecoveryArmed = false
	private val idrHandler = Handler(Looper.getMainLooper())
	private val pictureProgress = com.hdrdualcontroller.app.stream.PictureProgressWatchdog()
    private var priorPictureStats: LongArray? = null
    private fun pictureStallDetails(stats: LongArray?, prior: LongArray?): String {
        fun delta(i: Int): String = if(stats != null && prior != null && i < stats.size && i < prior.size && stats[i] >= prior[i]) (stats[i] - prior[i]).toString() else "unknown"
        return "bytes=" + delta(1) + ", assembled=" + delta(2) + ", submitted=" + delta(4) + ", decoded=" + delta(5) + ", released=" + delta(27) + ", recovery skips=" + delta(20) + ", rejects=" + delta(21) + ", release failures=" + delta(32) + ", FSR=" + (scaler != null)
    }
	/** Monitor ongoing picture progress, including a stall after the first released frame. */
	private val startupIdrWatchdog = object : Runnable {
		override fun run() {
			if(_state.value !is StreamStateConnected) { pictureProgress.reset(); return }
			val stats = session?.getStreamStats()
			val target = surface?.takeIf { it.isValid }
			val eligible = stats != null && stats.size > 27 && target != null &&
				!surfaceLost && !pictureRecoveryArmed && surfaceWidth > 0 && surfaceHeight > 0 && decoderAttached() &&
                !(autoAway && stats.getOrNull(36) == 1L) // native Away IDR episode owns recovery
			val prior = priorPictureStats
            priorPictureStats = if(eligible) stats else null
			when(pictureProgress.sample(android.os.SystemClock.elapsedRealtime(),
				stats?.getOrNull(27) ?: 0L, stats?.getOrNull(1) ?: 0L, eligible)) {
				com.hdrdualcontroller.app.stream.PictureProgressWatchdog.Action.KEYFRAME ->
					{ backgroundLog("Picture stall watchdog: " + pictureStallDetails(stats, prior)); requestKeyframes("picture release stalled", retryBurst = false) }
				com.hdrdualcontroller.app.stream.PictureProgressWatchdog.Action.REBUILD -> {
					backgroundLog("Picture stall rebuild: " + pictureStallDetails(stats, prior))
                    // Reuse the normal surface recovery path. Do not reconnect or submit synthetic input.
                    if(scaler == null) {
					pictureRecoveryArmed = true
					recoverPicture(target, surfaceWidth, surfaceHeight, "video ingress continued without picture release")
                    } else requestKeyframes("picture release stalled on FSR output", retryBurst = false)
				}
				else -> Unit
			}
			lifecycleHandler.postDelayed(this, 1000)
		}
	}

	/** The activity left the screen without PiP. The next real surface must rebuild the decoder. */
	fun armPictureRecovery() { pictureRecoveryArmed = true }

	/**
	 * Puts the existing session's decoder back on [surface] and asks for a keyframe.
	 * The Remote Play connection is not restarted. Returns false while the surface is not ready.
	 */
	fun decoderAttached(): Boolean = decoderSurface != null && session?.hasVideoDecoder() == true
	fun fsrActive(): Boolean = scaler != null
	@Volatile var fsrTimingLine: String = ""
		private set

	fun pictureLost(): Boolean
	{
		if(session == null) return false
		return surfaceLost || decoderSurface == null || session?.hasVideoDecoder() != true
	}

	fun recoverPicture(surface: Surface?, width: Int, height: Int, reason: String): Boolean
	{
		val stateNow = _state.value
		val sessionLive = session != null && stateNow !is StreamStateQuit && stateNow !is StreamStateCreateError &&
			stateNow !is StreamStatePsnError && stateNow !== StreamStateIdle
		val valid = surface?.takeIf { it.isValid }
		val nativeAttached = decoderAttached()
		when(com.hdrdualcontroller.app.stream.StreamResumePolicy.picture(
			sessionLive, valid != null, width, height, surfaceLost || !nativeAttached, nativeAttached,
			pictureRecoveryArmed, valid != null && this.surface === valid && nativeAttached))
		{
			com.hdrdualcontroller.app.stream.StreamResumePolicy.Picture.WAIT ->
			{
				if(sessionLive)
				{
					pictureRecoveryArmed = true
					backgroundLog("picture recovery waiting for a surface (" + reason + ")")
				}
				return false
			}
			com.hdrdualcontroller.app.stream.StreamResumePolicy.Picture.KEYFRAME ->
			{
				pictureRecoveryArmed = false
				requestKeyframes(reason)
				backgroundLog("picture recovery keyframe only (" + reason + ")")
				return nativeAttached
			}
			com.hdrdualcontroller.app.stream.StreamResumePolicy.Picture.REATTACH ->
			{
				pictureRecoveryArmed = false
				session?.setSurface(null)
				decoderSurface = null
				this.surface = null
				surfaceLost = true
				backgroundLog("picture recovery reattaching decoder (" + reason + ")")
				val target = valid ?: return false
				applyOutputSurface(target, width, height, surfaceAttachment)
				val attached = decoderAttached()
				if(!attached)
					backgroundLog("picture recovery did not attach the decoder (" + reason + ")")
				return attached
			}
		}
	}

	/** Asks the console for a keyframe, now and twice more shortly after (the first request can arrive before the new decoder is ready). */
	private fun requestKeyframes(why: String, retryBurst: Boolean = true)
	{
		idrHandler.removeCallbacksAndMessages(null)
		val target = session ?: return
		val baseline = if(retryBurst) runCatching { target.getStreamStats()?.getOrNull(27) }.getOrNull() else null
		fun send(n: Int)
		{
			if(session !== target || _state.value !is StreamStateConnected || !decoderAttached())
				return
			if(n > 1 && !com.hdrdualcontroller.app.stream.StreamResumePolicy.shouldRetryKeyframe(
				baseline, runCatching { target.getStreamStats()?.getOrNull(27) }.getOrNull())) return
			val ok = runCatching { target.requestIdr() }.isSuccess
			if(n == 1)
				backgroundLog("keyframe requested (" + why + ")" + if(ok) "" else ", request failed")
		}
		send(1)
		if(retryBurst && !autoAway) {
            idrHandler.postDelayed({ send(2) }, 400)
            idrHandler.postDelayed({ send(3) }, 1200)
        }
	}

	private fun applyOutputSurface(surface: Surface, width: Int, height: Int, attachment: Int = activeSurfaceAttachment)
	{
		// During PIN entry, ignore repeated callbacks for the same live surface.
		if(state.value is StreamStateLoginPinRequest && !surfaceLost && this.surface === surface && surface.isValid)
			return
		val sameSurface = this.surface === surface && !surfaceLost && decoderSurface != null &&
			session?.hasVideoDecoder() == true
		if(!surface.isValid) {
			backgroundLog("surface change ignored: output surface is invalid")
			return
		}
		// A PiP resize can emit several callbacks on the same Surface. Do not
		// trigger another display mode vote unless the surface/profile changed.
		val hint = displayRefreshHint
		val rate = hint ?: connectInfo.videoProfile.maxFPS.toFloat()
		val mode = if(hint != null) Surface.CHANGE_FRAME_RATE_ALWAYS else Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS
		if(!sameSurface || rate != lastSurfaceVoteRate || mode != lastSurfaceVoteMode) {
			if(runCatching { surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE, mode) }.isSuccess) {
				lastSurfaceVoteRate = rate
				lastSurfaceVoteMode = mode
			}
		}
		displayRefreshSurface = if(hint != null) surface else null
		if(sameSurface && (width != surfaceWidth || height != surfaceHeight))
			backgroundLog("surface resized to " + width + "x" + height + "; existing decoder retained")
		surfaceWidth = width
		surfaceHeight = height
		this.surface = surface
		if(attachment != 0) activeSurfaceAttachment = attachment
		val profile = connectInfo.videoProfile
		if (!sameSurface) routeWindow(surface, width, height)
		else if (waitingForLargerOutput && width >= profile.width.toInt() && height >= profile.height.toInt()) {
			// EGL needs exclusive ownership of the window. Only retry size failures.
			backgroundLog("FSR: retry after eligible resize ${width}x$height")
			if (decoderSurface != null) session?.setSurface(null)
			routeWindow(surface, width, height, retry = true)
		} else scaler?.resize(width, height)
		if(surfaceLost)
		{
			surfaceLost = false
			val gap = if(surfaceLostAtMs > 0L) android.os.SystemClock.elapsedRealtime() - surfaceLostAtMs else 0L
			surfaceLostAtMs = 0L
			backgroundLog("surface reattached (" + width + "x" + height + "), no-surface interval " + gap +
				" ms; decoder restarted without reconnecting")
			requestKeyframes("picture recovery after the surface came back")
			syncAudioAfterResume("surface reattached")
		}
	}

	private fun applyRecoveredSurface(holder: SurfaceHolder, width: Int, height: Int, attachment: Int)
	{
		if(pictureRecoveryArmed && holder.surface?.isValid == true)
		{
			// Home destroyed or froze the output. Rebuild even if Android reused the Surface object.
			pictureRecoveryArmed = false
			surfaceLost = true
			if(this.surface === holder.surface) this.surface = null
			if(decoderSurface != null || session?.hasVideoDecoder() == true)
			{
				session?.setSurface(null)
				decoderSurface = null
			}
		}
		applyOutputSurface(holder.surface, width, height, attachment)
	}

	fun attachToSurfaceView(surfaceView: SurfaceView)
	{
		val attachment = ++surfaceAttachment
		surfaceView.holder.addCallback(object: SurfaceHolder.Callback {
			override fun surfaceCreated(holder: SurfaceHolder)
			{
				if(attachment != surfaceAttachment) return
				val surface = holder.surface ?: return
				if(!surface.isValid) return
				val width = surfaceWidth.takeIf { it > 0 } ?: 0
				val height = surfaceHeight.takeIf { it > 0 } ?: 0
				if(width <= 0 || height <= 0) return
				applyRecoveredSurface(holder, width, height, attachment)
			}

			override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int)
			{
				if(attachment != surfaceAttachment) return
				applyRecoveredSurface(holder, width, height, attachment)
			}

			override fun surfaceDestroyed(holder: SurfaceHolder)
			{
				// Ignore a late callback from a replaced view; never detach the new output.
				if(attachment != activeSurfaceAttachment) return
				activeSurfaceAttachment = 0
				this@StreamSession.surface = null
				outputGeneration++
				decoderSurface = null
				displayRefreshSurface = null
				lastSurfaceVoteRate = null
				lastSurfaceVoteMode = null
				idrHandler.removeCallbacksAndMessages(null)
				if(!surfaceLost) surfaceLostAtMs = android.os.SystemClock.elapsedRealtime()
				surfaceLost = true
				backgroundLog("surface lost: video decoding stopped (the decoder output surface is detached), session, audio and input keep running")
				session?.setSurface(null)
				scaler?.close()
				scaler = null
			}
		})
	}

	fun attachToTextureView(textureView: TextureView)
	{
		textureView.surfaceTextureListener = object: TextureView.SurfaceTextureListener {
			override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int)
			{
				if(surfaceTexture != null)
					return
				surfaceTexture = surface
				this@StreamSession.surface = Surface(surfaceTexture)
				decoderSurface = this@StreamSession.surface
				session?.setSurface(this@StreamSession.surface)
			}

			override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean
			{
				// return false if we want to keep the surface texture
				return surfaceTexture == null
			}

			override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) { }
			override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
		}

		val surfaceTexture = surfaceTexture
		if(surfaceTexture != null)
			textureView.setSurfaceTexture(surfaceTexture)
	}

	fun setLoginPin(pin: String)
	{
		if(pin.length == 4 && pin.all { it in '0'..'9' })
		{
			session?.setLoginPin(pin)
			// Leave the PIN dialog as soon as the four digits are forwarded. A wrong PIN
			// raises LoginPinRequest again; a correct PIN continues the existing handshake.
			if(_state.value is StreamStateLoginPinRequest)
				_state.postValue(StreamStateConnecting)
		}
	}
}
