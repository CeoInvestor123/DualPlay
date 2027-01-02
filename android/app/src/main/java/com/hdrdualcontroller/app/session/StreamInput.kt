package com.hdrdualcontroller.app.session

import android.content.Context
import android.hardware.*
import android.view.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.OnLifecycleEvent
import com.hdrdualcontroller.app.common.Preferences
import android.util.Log
import com.hdrdualcontroller.app.dualsense.DualSenseEdge
import com.hdrdualcontroller.app.dualsense.DualSenseEdgeMonitor
import com.hdrdualcontroller.app.input.ButtonMapping
import com.hdrdualcontroller.app.input.SystemInput
import com.hdrdualcontroller.app.input.LiveMath
import com.hdrdualcontroller.app.input.LiveSnapshot
import com.hdrdualcontroller.app.input.ControllerLayout
import com.hdrdualcontroller.app.input.ControllerProfile
import com.hdrdualcontroller.app.input.MapSource
import com.hdrdualcontroller.app.input.OrientationTracker
import com.hdrdualcontroller.app.lib.ControllerState
import com.hdrdualcontroller.app.touchcontrols.DPadMath

class StreamInput(val context: Context, val preferences: Preferences)
{
	var controllerStateChangedCallback: ((ControllerState) -> Unit)? = null
	var onFnShortcut: ((com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.Action) -> Unit)? = null
	private var lastSensorSubmissionNs = 0L
	private var analogThread: android.os.HandlerThread? = null
	private var analogHandler: android.os.Handler? = null
	@Volatile private var localImmediateInput = false
	private var analogPending = false
	private var analogQueuedNs = 0L
	private var analogSourceEventMs: Long? = null
	private var scheduledAtNs = 0L
	private var analogDelayMs = 0L
	private val analogRuns = com.hdrdualcontroller.app.dualsense.ControllerTimingWindow()
	private var lastAnalogAt = 0L
	private var processingCostMs = 0.0
	private var thermalCheckedAt = -1000L
	private var thermalStatus = 0
	@Volatile private var effectiveProcessingHz = 500
	val fasterDeliveryAllowed: Boolean get() = ControllerProcessingPolicy.unbufferedAllowed(thermalStatus, recoveryProbe.analogConservative(android.os.SystemClock.elapsedRealtime()))
	private var lastMotionDevice = -1
	private var lastMotionSampleMs = 0L
	private var lastKeySampleMs = 0L
	private var hidMotionReleaseMs = 0L
	private var hidKeyReleaseMs = 0L
	private var processingBackoffUntil = 0L
	@Volatile private var historicalSamples = 0
	private var diagHistorical = 0
	@Volatile private var historicalOffered = 0
	private var diagHistoricalOffered = 0
    private val androidEventAge = com.hdrdualcontroller.app.dualsense.DispatchLatencySamples()
    private fun recordAndroidAge(eventMs: Long) {
        val nowMs = android.os.SystemClock.uptimeMillis()
        if(eventMs > 0 && eventMs <= nowMs) synchronized(androidEventAge) {
            androidEventAge.record(nowMs * 1_000_000L, (nowMs - eventMs) * 1_000_000L)
        }
    }
	private var analogTask: Runnable? = null
	private val recoveryProbe = ControllerRecoveryProbe()
	val recoveryConservative: Boolean get() = recoveryProbe.conservative
	fun isolatingController(): Boolean = recoveryProbe.isolating(android.os.SystemClock.elapsedRealtime())

	@Synchronized fun beginControllerRecovery() {
		recoveryProbe.begin(android.os.SystemClock.elapsedRealtime())
		cancelAnalog(stop = true)
		hidLatest = null; hidState = null; lastHidKey = null
		lastHidSnapshotAt = 0L; lastHidChangeAt = 0L
		pipRouting.preferAndroid()
		watchdogReset()
		releaseAll("controller recovery: clear all sources")
		touchLog("Controller recovery: waiting for real input; Android-first isolation, then HID fallback if needed")
	}

	private fun observeRecovery(source: ControllerRecoveryProbe.Route, meaningful: Boolean) {
		if(recoveryProbe.observe(source, meaningful, android.os.SystemClock.elapsedRealtime())) {
			touchLog("Controller recovery: meaningful " + source.name + " input observed; verify console response separately")
		}
	}
	private fun runAnalog(task: Runnable) {
		synchronized(this) {
			if(analogTask !== task || !analogPending) return
			analogTask = null
			analogPending = false
			if(pipRouting.allowsGameplay && !gameInputSuppressed && !autoPaused) {
				val start = android.os.SystemClock.elapsedRealtimeNanos()
				lastAnalogAt = android.os.SystemClock.uptimeMillis()
				com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.withSourceEvent(analogSourceEventMs) {
                    com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.observeFrom(analogQueuedNs) { controllerStateUpdated() }
                }
				processingCostMs = processingCostMs * 0.85 + (android.os.SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0 * 0.15
				analogRuns.record(start)
				if (ControllerProcessingPolicy.workerLate(start - scheduledAtNs, analogDelayMs)) processingBackoffUntil = lastAnalogAt + 5000L
			}
		}
	}

	// Only actual incoming analog events schedule work. No busy loop or fabricated reports.
	// Buttons, hats, releases and ownership changes remain synchronous.
	private fun queueAnalog(allowInline: Boolean) {
        if(!pipRouting.allowsGameplay || gameInputSuppressed || autoPaused) return
        val now = android.os.SystemClock.uptimeMillis()
        if(now - thermalCheckedAt >= 1000L) {
            thermalCheckedAt = now
            thermalStatus = runCatching { context.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus ?: 0 }.getOrDefault(0)
        }
        if(allowInline && ControllerProcessingPolicy.immediateLocal(localImmediateInput, preferences.controllerProcessingHz,
            thermalStatus, processingCostMs, now < processingBackoffUntil, recoveryProbe.analogConservative(android.os.SystemClock.elapsedRealtime()))) {
            cancelAnalog()
            val start = android.os.SystemClock.elapsedRealtimeNanos()
            lastAnalogAt = now
            effectiveProcessingHz = 1000
            com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.observeFrom(start) { controllerStateUpdated() }
            processingCostMs = processingCostMs * 0.85 + (android.os.SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0 * 0.15
            analogRuns.record(start)
            return
        }
        if(analogPending) {
			// The pending task consumes the newest stick state. Measure from that event.
			analogQueuedNs = android.os.SystemClock.elapsedRealtimeNanos()
        analogSourceEventMs = com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.sourceEventMs()
			// A fresh real sample can dispatch a due worker job inline; never bypass pacing.
			val task = analogTask
			if(allowInline && task != null && ControllerProcessingPolicy.pendingDue(analogQueuedNs, scheduledAtNs, analogDelayMs)) {
				analogHandler?.removeCallbacks(task)
				runAnalog(task)
			}
			return
		}
		val requested = if(recoveryProbe.analogConservative(android.os.SystemClock.elapsedRealtime())) minOf(preferences.controllerProcessingHz.takeIf { it > 0 } ?: 250, 250) else preferences.controllerProcessingHz
		if (processingCostMs >= 1.0) processingBackoffUntil = now + 5000L
		effectiveProcessingHz = ControllerProcessingPolicy.ceiling(requested, thermalStatus,
			processingCostMs, now < processingBackoffUntil)
		val delay = (lastAnalogAt + (1000L + effectiveProcessingHz - 1) / effectiveProcessingHz - now).coerceAtLeast(0L)
        // A fresh real event that is already due does not need a Handler hop.
        // Keep the same thermal/load ceiling and measure this as a real dispatch.
        if (delay == 0L && allowInline) {
            val start = android.os.SystemClock.elapsedRealtimeNanos()
            lastAnalogAt = now
            com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.observeFrom(start) { controllerStateUpdated() }
            processingCostMs = processingCostMs * 0.85 + (android.os.SystemClock.elapsedRealtimeNanos() - start) / 1_000_000.0 * 0.15
            analogRuns.record(start)
            return
        }
        if(analogHandler == null) {
			val priority = if(preferences.controllerInputFirst) android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY else android.os.Process.THREAD_PRIORITY_FOREGROUND
            val worker = android.os.HandlerThread("FirstSinAnalogInput", priority).also { it.start() }
			analogThread = worker
			analogHandler = android.os.Handler(worker.looper)
		}
		analogQueuedNs = android.os.SystemClock.elapsedRealtimeNanos()
        analogSourceEventMs = com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.sourceEventMs()
		analogPending = true
		scheduledAtNs = analogQueuedNs
		analogDelayMs = delay
		val task = object : Runnable { override fun run() = runAnalog(this) }
		analogTask = task
		val handler = analogHandler
		val posted = if(delay == 0L) handler?.post(task) else handler?.postDelayed(task, delay)
		if(posted != true) runAnalog(task)
	}

	private fun cancelAnalog(stop: Boolean = false) {
		analogTask?.let { analogHandler?.removeCallbacks(it) }
		analogTask = null
		analogPending = false
		if(stop) {
			analogThread?.quitSafely()
			analogThread = null
			analogHandler = null
			lastAnalogAt = 0L
			analogRuns.reset()
		}
	}


	// Run filtering at the sensor source only. Keys, touch, HID and sticks still submit immediately.
	@Synchronized
	private fun sensorStateUpdated() {
		val now = android.os.SystemClock.elapsedRealtimeNanos()
		if(now - lastSensorSubmissionNs < 8_000_000L) {
			statesSuppressed++
			return
		}
		lastSensorSubmissionNs = now
		controllerStateUpdated()
	}

	val controllerState: ControllerState get()
	{
		// NIXANI: the physical sources (key, motion and touchpad events) go through the controller profile (button mapping, stick
		// options); the on-screen touch controls are merged in afterwards and are never remapped.
		val raw = rawPhysical()
		val controllerState = sensorControllerState or profile.remap(raw, polledBits)

		val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
		@Suppress("DEPRECATION")
		when(if(usingControllerSensors) Surface.ROTATION_0 else windowManager.defaultDisplay.rotation) // los ejes del control no dependen de la pantalla
		{
			Surface.ROTATION_90 -> {
				controllerState.accelX *= -1.0f
				controllerState.accelZ *= -1.0f
				controllerState.gyroX *= -1.0f
				controllerState.gyroZ *= -1.0f
				controllerState.orientX *= -1.0f
				controllerState.orientZ *= -1.0f
			}
			else -> {}
		}

		// NIXANI: touch and physical controller are merged (buttons OR'ed, analog values: larger magnitude).
		return InputMerge.merge(controllerState, touchSources.merged())
	}

	/** The physical controller (key, motion and touchpad events) before any mapping. */
	private fun rawPhysical(): ControllerState
	{
		val recoveredHid = hidState?.takeIf { synchronized(watchdog) { watchdog.feeding } }
		// HID touch coordinates are the DualSense report values. Prefer them over the
		// captured Android touchpad path, whose axis range can place the cursor wrong.
		if(recoveredHid != null) return recoveredHid or hidPadSnapshot() or padControllerState
		var raw = keyControllerState or motionControllerState or hidPadSnapshot() or padControllerState
		hidState?.let { hid ->
			// Drop the HID channel that Android has actually recovered. Keep the
			// independent missing channel until its first usable input.
			val bridge = pipRouting.feedHid
			val keys = !bridge || pipRouting.needsHidKeys
			val motion = !bridge || pipRouting.needsHidMotion
			raw = raw or hid.copy(
				buttons = if(keys) hid.buttons else if(motion) hid.buttons and DPadMath.ALL_MASK else 0U,
				l2State = if(motion) hid.l2State else 0.toUByte(), r2State = if(motion) hid.r2State else 0.toUByte(),
				leftX = if(motion) hid.leftX else 0.toShort(), leftY = if(motion) hid.leftY else 0.toShort(),
				rightX = if(motion) hid.rightX else 0.toShort(), rightY = if(motion) hid.rightY else 0.toShort())
		}
		// prioritize motion controller's l2 and r2 over key
		// (some controllers send only key, others both but key earlier than full press)
		// When the DualSense HID report is feeding, keep its trigger sample. A stale
		// motion value must not hold the live readout after the report has released.
		val hidFeeding = hidState != null
		if(!hidFeeding && motionControllerState.l2State > 0U)
			raw.l2State = motionControllerState.l2State
		if(!hidFeeding && motionControllerState.r2State > 0U)
			raw.r2State = motionControllerState.r2State
		return raw
	}

	/** NIXANI v29: which physical buttons are down and the raw stick and trigger values, for the live highlight on the mapping sheet. */
	fun liveSnapshot(): LiveSnapshot = LiveMath.snapshot(rawPhysical(), polledBits)

	private val sensorControllerState = ControllerState() // from Motion Sensors
	private val keyControllerState = ControllerState() // from KeyEvents
	private val motionControllerState = ControllerState() // from MotionEvents
	private val padControllerState = ControllerState() // from the DualSense touchpad (captured pointer)
	@Volatile private var hidState: ControllerState? = null // NIXANI v34: whole pad read from the HID report while foreground fallback is active

	/** NIXANI v34: controller state read from the HID report (picture-in-picture), or null when that source stops. */
	// ---- NIXANI v37: DualSense touchpad read from the HID input report (poller thread) ----
	private val hidPadState = ControllerState()
	private val hidTouchIds = arrayOf<UByte?>(null, null)
	private var hidTouchLogged = false
	private var capturedTouchLogged = false
	private var capturedPathLogged = false

	/**
	 * The touchpad click and the two touch points from the controller's report. This is the main touchpad path: over Bluetooth Android
	 * exposes the DualSense touchpad as a mouse/touchpad device whose events go to the pointer, so they never reach the game otherwise.
	 * Only forwarded while the gameplay window owns input. [state] null = controller gone / reads failed: release everything.
	 */
	@Synchronized
	fun onHidTouchpad(state: DualSenseEdge.TouchpadState?)
	{
		if(!pipRouting.allowsGameplay || (state != null && isolatingController())) return
		synchronized(hidPadState)
		{
			if(state == null)
			{
				for(i in 0..1) hidTouchIds[i]?.let { hidPadState.stopTouch(it) }
				hidTouchIds[0] = null; hidTouchIds[1] = null
				hidPadState.buttons = 0U
			}
			else
			{
				for(i in 0..1)
				{
					val p = state.points[i]
					if(p.down)
					{
						val x = DualSenseEdge.scaleTouch(p.x, DualSenseEdge.TOUCH_RAW_MAX_X, ControllerState.TOUCHPAD_WIDTH.toInt()).toUShort()
						val y = DualSenseEdge.scaleTouch(p.y, DualSenseEdge.TOUCH_RAW_MAX_Y, ControllerState.TOUCHPAD_HEIGHT.toInt()).toUShort()
						val id = hidTouchIds[i]
						if(id == null)
							hidPadState.startTouch(x, y)?.let { hidTouchIds[i] = it }
						else
							hidPadState.setTouchPos(id, x, y)
					}
					else
					{
						hidTouchIds[i]?.let { hidPadState.stopTouch(it) }
						hidTouchIds[i] = null
					}
				}
				val wasDown = hidPadState.buttons and ControllerState.BUTTON_TOUCHPAD != 0U
				hidPadState.buttons = if(state.click) ControllerState.BUTTON_TOUCHPAD else 0U
				if(state.click && !wasDown && !hidTouchLogged)
				{
					hidTouchLogged = true
					touchLog("DualSense: first touchpad press (HID report path" + (if(profile.touchpadPressOnly) ", touchpad press only: finger positions are not sent" else "") + ")")
				}
			}
		}
		controllerStateUpdated()
	}

	private fun hidPadSnapshot(): ControllerState = synchronized(hidPadState)
	{
		hidPadState.copy(touches = Array(hidPadState.touches.size) { i -> hidPadState.touches[i].copy() })
	}

	/**
	 * NIXANI v37: the whole pad read from the HID report (poller thread). It is always remembered ([hidLatest], for the input watchdog) but
	 * only fed to the game while the foreground bridge is active or the foreground watchdog finds Android events missing.
	 */
	@Synchronized
	fun onHidState(sample: ControllerState?, observedAfterMs: Long = 0L, deviceId: Int = -1)
	{
		if(!pipRouting.allowsGameplay || isolatingController()) return
        if(sample == null) menuHidGate.capture(null)
        val state = if(!gameInputSuppressed) sample?.let(menuHidGate::filter) else sample
		val previousHid = hidLatest
		hidLatest = state
		var reconciled = false
		if(state != null)
		{
			controllerSeen = true
			val now = android.os.SystemClock.elapsedRealtime()
			lastHidSnapshotAt = now
            // A real HID release must defeat a latched Android motion/key value immediately.
            // The monitor supplies the request start in uptime, not the callback arrival time:
            // never erase a newer Android press, and never reconcile a different controller.
            if(!gameInputSuppressed && !autoPaused && deviceId == activeDeviceId && deviceId >= 0 && observedAfterMs > 0) {
                val release = HidReleaseReconciliation.apply(previousHid, state, motionControllerState,
                    keyControllerState, lastMotionSampleMs, lastKeySampleMs, observedAfterMs)
                if(release.motion) hidMotionReleaseMs = maxOf(hidMotionReleaseMs, observedAfterMs)
                if(release.keys) hidKeyReleaseMs = maxOf(hidKeyReleaseMs, observedAfterMs)
                reconciled = release.motion || release.keys
                if(reconciled) touchLog("Controller input: confirmed HID release reconciled stale Android axes/triggers")
            }
            // Compare only gamepad buttons/axes; PS and touchpad can be routed
			// through separate Android paths. Wide tolerance ignores stick noise.
			val buttons = (keyControllerState.buttons or motionControllerState.buttons) and
				(ControllerState.BUTTON_PS or ControllerState.BUTTON_TOUCHPAD).inv()
			val hidButtons = state.buttons and (ControllerState.BUTTON_PS or ControllerState.BUTTON_TOUCHPAD).inv()
			val m = motionControllerState
			val mismatch = buttons != hidButtons ||
				kotlin.math.abs(state.leftX.toInt() - m.leftX.toInt()) > 8000 ||
				kotlin.math.abs(state.leftY.toInt() - m.leftY.toInt()) > 8000 ||
				kotlin.math.abs(state.rightX.toInt() - m.rightX.toInt()) > 8000 ||
				kotlin.math.abs(state.rightY.toInt() - m.rightY.toInt()) > 8000 ||
				kotlin.math.abs(state.l2State.toInt() - maxOf(m.l2State.toInt(), keyControllerState.l2State.toInt())) > 48 ||
				kotlin.math.abs(state.r2State.toInt() - maxOf(m.r2State.toInt(), keyControllerState.r2State.toInt())) > 48
			val recovery = synchronized(watchdog) { watchdog.onHidSnapshot(now, mismatch && !gameInputSuppressed && !autoPaused) }
			if(recovery == InputWatchdog.Change.STOPPED) {
				touchLog("Controller watchdog: matching Android and HID samples confirmed input recovery")
				applyHidFeed()
			}
			val key = listOf<Any>(state.buttons, state.l2State, state.r2State, state.leftX, state.leftY, state.rightX, state.rightY)
			if(key != lastHidKey)
			{
				if(state.buttons != 0U && state.buttons != (lastHidKey?.get(0) as? UInt ?: 0U))
					onControllerButton?.invoke()
				lastHidKey = key
				lastHidChangeAt = now
				val inUse = state.buttons != 0U || state.l2State.toInt() != 0 || state.r2State.toInt() != 0 ||
					!InputWatchdog.centred(state.leftX.toInt(), state.leftY.toInt(), state.rightX.toInt(), state.rightY.toInt())
				synchronized(watchdog) { watchdog.onHidChanged(now, inUse) }
				if(inUse && recoveryProbe.canBridge(now) && !gameInputSuppressed && !autoPaused) {
					pipRouting.beginStartup()
				}
				if(inUse && (pipRouting.feedHid || synchronized(watchdog) { watchdog.feeding }) && !gameInputSuppressed && !autoPaused)
					observeRecovery(ControllerRecoveryProbe.Route.HID, true)
			} else if(!reconciled) return // heartbeat only; no duplicate gameplay submission
		}
		else {
			lastHidKey = null
			lastHidSnapshotAt = 0L
			synchronized(watchdog) { watchdog.expireHid() }
		}
		if(reconciled && hidState == null && !pipRouting.feedHid && !synchronized(watchdog) { watchdog.feeding }) controllerStateUpdated()
		else applyHidFeed()
	}

	private fun applyHidFeed()
	{
		val feed: ControllerState? = null // never submit gameplay from a polled snapshot
		if(feed == null && hidState == null)
			return
		hidState = feed
		controllerStateUpdated()
	}

	@Volatile private var lastHidSnapshotAt = 0L
	@Volatile private var hidLatest: ControllerState? = null
	@Volatile private var lastHidKey: List<Any>? = null
	@Volatile private var lastHidChangeAt = 0L
	private val watchdog = InputWatchdog()
	private val pipRouting = PipInputRouting()
	/** PiP retains the video and monitor but does not own gameplay input. */
	var hidAlways: Boolean
		get() = pipRouting.inPip
		@Synchronized set(value) {
			if(value) {
				setWindowInputActive(false, "PiP entered")
				pipRouting.enterPip()
			} else {
				setWindowInputActive(false, "PiP state cleared")
				pipRouting.reset()
			}
			applyHidFeed()
		}

	val windowInputActive: Boolean get() = pipRouting.allowsGameplay

	/** All submission paths share this gate, including HID, touchpad, Edge polling and sensors. */
	@Synchronized
	fun setWindowInputActive(active: Boolean, reason: String) {
		val wanted = active && !pipRouting.inPip
		if(pipRouting.windowActive == wanted) return
		if(!wanted) { pipRouting.setWindowActive(false); cancelAnalog(stop = true) }
		// Discard the launcher/dialog's cached physical state rather than replaying it into the game.
		hidLatest = null
		lastHidSnapshotAt = 0L
		hidState = null
		lastHidKey = null
		lastHidChangeAt = 0L
		releaseAll("input ownership: " + reason)
		watchdogReset()
		if(wanted) {
			pipRouting.setWindowActive(true)
			pipRouting.preferAndroid()
			reloadProfile(log = false)
			connectedGamepad()?.let { noteController(it, it.sources) }
			controllerStateUpdated()
		} else {
			// releaseAll is gated; send one explicit neutral state under the same lock.
			controllerStateChangedCallback?.invoke(ControllerState())
		}
		touchLog("Controller ownership: " + (if(wanted) "gameplay window active; Android events own input" else "Android owns focus; neutral sent and gameplay inputs blocked") + " (" + reason + ")")
	}

	fun inputRoute(): String = when {
		!windowInputActive -> "android"
		autoPaused || gameInputSuppressed -> "paused"
		pipRouting.feedHid || synchronized(watchdog) { watchdog.feeding } -> "bridge"
		else -> "game"
	}

	/** Wait for real foreground window focus before enabling the HID return bridge. */
	@Synchronized fun beginPipInputReturn() {
		if(!pipRouting.beginReturn()) return
		watchdogReset()
		touchLog("PiP input return started; waiting for foreground window focus")
	}

	@Synchronized fun cancelPipInputReturn() {
		if(!pipRouting.returning) return
		// Do not silently reopen a gate. A later verified focus callback will re-arm it.
		setWindowInputActive(false, "PiP recovery cancelled")
		pipRouting.reset()
		watchdogReset()
		touchLog("Background: PiP input return cancelled")
	}

	/** Arm HID while the newly connected game waits for its first usable Android event. */
    fun armControllerStartup(reason: String) {
        pipRouting.preferAndroid()
        watchdogReset()
        touchLog("Controller input: Android events own gameplay (" + reason + ")")
    }

	/** Re-send a current, mapped state after native feedback becomes ready. */
	fun refreshConnectedInput() {
		reloadProfile(log = false)
		if(!gameInputSuppressed && !autoPaused) {
			// A pad that was paired before opening the stream may not emit a device-added callback.
			if(activeDeviceId == -1 || InputDevice.getDevice(activeDeviceId) == null) {
				activeDeviceId = -1
				connectedGamepad()?.let { noteController(it, it.sources) }
			}
			armControllerStartup("session connected")
		}
		controllerStateUpdated()
	}

	private fun confirmPipAndroidEvent(event: PipInputRouting.Event, device: InputDevice?) {
		if(!pipRouting.feedHid) return
		val dualSense = device?.let { DualSenseEdge.isDualSense(it.vendorId, it.productId, it.name) } == true ||
			(activeDeviceId != -1 && InputDevice.getDevice(activeDeviceId)?.let {
				DualSenseEdge.isDualSense(it.vendorId, it.productId, it.name)
			} == true)
		if(pipRouting.confirmAndroidEvent(event, dualSense)) {
			applyHidFeed()
			touchLog("Controller input: Android " + event.name.lowercase() + " recovered; HID keys=" +
				pipRouting.needsHidKeys + ", HID axes=" + pipRouting.needsHidMotion)
		}
	}
	/** Called (main thread) when the watchdog finds that the events are lost, so the stream window can ask for the focus back. */
	var onEventsLost: (() -> Unit)? = null

	/** True when the HID report changed within the last [ms] milliseconds. */
	fun hidChangedWithin(ms: Long): Boolean = lastHidChangeAt != 0L && android.os.SystemClock.elapsedRealtime() - lastHidChangeAt <= ms

	/** A new session or the window got its focus back: the "no events" clock starts now. */
	fun watchdogReset()
	{
		synchronized(watchdog) { watchdog.reset(android.os.SystemClock.elapsedRealtime()) }
		applyHidFeed()
	}

	private fun noteRealEvent()
	{
		val change = synchronized(watchdog) { watchdog.onRealEvent(android.os.SystemClock.elapsedRealtime()) }
		if(change == InputWatchdog.Change.STOPPED)
		{
			touchLog("Background: input watchdog: joystick/key events are arriving again, feeding from the HID report stopped")
			applyHidFeed()
		}
	}

	/**
	 * NIXANI v37: called about every 500 ms from the stream window. When the controller changes in the HID report but no joystick or key
	 * event arrived for over 2 s, Android is not delivering the pad to this window: the stale event state (a stick or trigger that
	 * would stay held for ever) is cleared and the game is fed from the HID report until real events return. Also clears a stick or
	 * trigger the events say is held while the HID report says it is released.
	 */
	@Synchronized
	fun watchdogTick()
	{
		if(!pipRouting.allowsGameplay) return
		// NIXANI v39: while auto-pause holds the stream the pad is meant to be idle / held back: never trip, and stop feeding from the HID report
		if(autoPaused || gameInputSuppressed)
		{
			if(synchronized(watchdog) { watchdog.feeding })
			{
				watchdogReset()
				touchLog("Background: input watchdog: stopped feeding from the HID report (auto-pause is active)")
			}
			else
				synchronized(watchdog) { watchdog.reset(android.os.SystemClock.elapsedRealtime()) }
			return
		}
		val now = android.os.SystemClock.elapsedRealtime()
		if(lastHidSnapshotAt == 0L || now - lastHidSnapshotAt > 350L) {
			val expiredFallback = synchronized(watchdog) { watchdog.expireHid() }
			if(expiredFallback) touchLog("Controller recovery: HID report expired; standard Android input remains available")
			if(hidLatest != null || hidState != null) {
				hidLatest = null
				lastHidKey = null
				applyHidFeed()
			}
			return
		}
		val (change, quiet) = synchronized(watchdog) { Pair(watchdog.tick(now), watchdog.quietFor(now)) }
		if(change == InputWatchdog.Change.STARTED)
		{
			touchLog("Background: WARNING input watchdog: the controller changes in the HID report but no joystick or key event arrived for " + quiet +
				" ms (Android is not delivering it to the stream window); the game is now fed from the HID report")
			keyControllerState.buttons = 0U
			motionControllerState.buttons = 0U
			synchronized(hatByDevice) { hatByDevice.clear() }
			clearEventAnalog("input events lost")
			applyHidFeed()
			onEventsLost?.invoke()
			return
		}
		val hid = hidLatest
		if(hid != null && quiet > InputWatchdog.STALE_MS && hid.l2State.toInt() == 0 && hid.r2State.toInt() == 0 &&
			InputWatchdog.centred(hid.leftX.toInt(), hid.leftY.toInt(), hid.rightX.toInt(), hid.rightY.toInt()))
		{
			val m = motionControllerState
			val stale = !InputWatchdog.centred(m.leftX.toInt(), m.leftY.toInt(), m.rightX.toInt(), m.rightY.toInt()) || m.l2State.toInt() != 0 || m.r2State.toInt() != 0 ||
				keyControllerState.l2State.toInt() != 0 || keyControllerState.r2State.toInt() != 0
			if(stale)
			{
				touchLog("Background: input watchdog: the events still hold a stick or trigger (L=(" + m.leftX + "," + m.leftY + ") R=(" + m.rightX + "," + m.rightY +
					") L2/R2=" + m.l2State + "/" + m.r2State + ") but the HID report shows it released and no event arrived for " + quiet + " ms: released")
				clearEventAnalog("stale stick/trigger")
			}
		}
	}

	private fun clearEventAnalog(reason: String)
	{
		motionControllerState.leftX = 0; motionControllerState.leftY = 0
		motionControllerState.rightX = 0; motionControllerState.rightY = 0
		motionControllerState.l2State = 0U; motionControllerState.r2State = 0U
		keyControllerState.l2State = 0U; keyControllerState.r2State = 0U
		controllerStateUpdated()
	}
	private val padTouchIds = HashMap<Int, UByte>() // id del puntero de Android -> id de toque de PlayStation
	// NIXANI: one entry per touch layer (on-screen controls, touchpad-only). Before v23 a single field was written by whichever
	// layer was listened to, and the on-screen controls were never listened to (see StreamActivity.onAttachFragment).
	private val touchSources = InputMerge.TouchSources()
	private var lastTouchMerged = ControllerState()
	private var mergeModeLogged = false
	private val loggedPresses = HashSet<String>()
	private val pressTracker = InputMerge.PressTracker()
	private val releaseLogCount = HashMap<String, Int>()
	private var dpadLogCount = 0
	private val pendingTouchLog = ArrayList<String>()

	/** Writes a line to the session log; returns false while there is no session yet (the line is then kept and sent later). */
	var touchLogSink: ((String) -> Boolean)? = null

	fun setTouchState(source: String, state: ControllerState)
	{
		touchSources.set(source, state)
		logTouchChange()
		controllerStateUpdated()
	}

	fun removeTouchSource(source: String)
	{
		touchSources.remove(source)
		controllerStateUpdated()
	}

	/** Called when the native session exists: starts a new "first press" round and flushes the queued Touch controls lines. */
	fun onSessionStarted(localImmediate: Boolean = false)
	{
		localImmediateInput = localImmediate
		loggedPresses.clear()
		mergeModeLogged = false
		logMergeMode()
		reloadProfile()
		logEdgePresence()
		flushTouchLog()
	}

	private fun physicalControllerNames(): String =
		try
		{
			val names = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter {
				!it.isVirtual && (it.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD || it.sources and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK)
			}.map { it.name }
			if(names.isEmpty()) "none" else names.joinToString(", ")
		}
		catch(_: Throwable) { "unknown" }

	private fun logMergeMode()
	{
		if(mergeModeLogged)
			return
		mergeModeLogged = true
		touchLog("Touch controls: merge mode: " + InputMerge.MODE_DESCRIPTION + "; on-screen controls " + (if(preferences.onScreenControlsEnabled) "on" else "off") +
			", touchpad only " + (if(preferences.touchpadOnlyEnabled) "on" else "off") + ", button haptics " + (if(preferences.buttonHapticEnabled) "on" else "off") +
			"; physical controllers: " + physicalControllerNames())
	}

	private fun logTouchChange()
	{
		val now = touchSources.merged()
		lastTouchMerged = now
		for(event in pressTracker.update(now, android.os.SystemClock.elapsedRealtime()))
		{
			if(event.pressed)
			{
				if(loggedPresses.add(event.name))
					touchLog("Touch controls: first press of " + event.name + " (physical controllers: " + physicalControllerNames() + ")")
			}
			else
			{
				val n = (releaseLogCount[event.name] ?: 0) + 1
				releaseLogCount[event.name] = n
				// the first few releases of each control; later ones only when the control was held suspiciously long
				if(n <= RELEASE_LOG_LIMIT || event.heldMs > LONG_HOLD_MS)
					touchLog("Touch controls: release of " + event.name + " (held " + event.heldMs + " ms)")
			}
		}
	}

	/**
	 * Stream paused, window focus lost or the touch layers went away: nothing may stay pressed. Physical key, hat and
	 * touchpad state go back to idle too, because the UP/hat-release that would clear them is delivered to another window.
	 */
	@Synchronized
	fun releaseAll(reason: String)
	{
        if(menuPulse.cancel() && pipRouting.allowsGameplay) controllerStateChangedCallback?.invoke(ControllerState())
		lastMotionDevice = -1
		val held = InputMerge.newlyPressed(ControllerState(), controllerState)
		touchSources.reset()
		keyControllerState.buttons = 0U
		keyControllerState.l2State = 0U
		keyControllerState.r2State = 0U
		motionControllerState.buttons = 0U
		motionControllerState.l2State = 0U
		motionControllerState.r2State = 0U
		motionControllerState.leftX = 0; motionControllerState.leftY = 0
		motionControllerState.rightX = 0; motionControllerState.rightY = 0
		synchronized(hatByDevice) { hatByDevice.clear() }
		padControllerState.buttons = 0U
		padTouchIds.values.forEach { padControllerState.stopTouch(it) }
		padTouchIds.clear()
		synchronized(hidPadState)
		{
			for(i in 0..1) hidTouchIds[i]?.let { hidPadState.stopTouch(it) }
			hidTouchIds[0] = null; hidTouchIds[1] = null
			hidPadState.buttons = 0U
		}
		polledBits = 0
		logTouchChange()
		if(held.isNotEmpty())
			touchLog("Touch controls: released " + held.joinToString(", ") + " (" + reason + ")")
		controllerStateUpdated()
	}

	/** First few D-pad events from the physical controller, to see in the session log whether a press ever lacks its release. */
	private fun dpadLog(text: String)
	{
		if(dpadLogCount >= DPAD_LOG_LIMIT)
			return
		dpadLogCount++
		touchLog("DualSense: dpad " + text)
	}

	private fun touchLog(line: String)
	{
		Log.i("DualPlay", line)
		synchronized(pendingTouchLog) { pendingTouchLog += line }
		flushTouchLog()
	}

	private fun flushTouchLog()
	{
		val sink = touchLogSink ?: return
		synchronized(pendingTouchLog)
		{
			while(pendingTouchLog.isNotEmpty())
			{
				if(!sink(pendingTouchLog[0]))
					return
				pendingTouchLog.removeAt(0)
			}
		}
	}

	private val buttonMapping = ButtonMapping.parse(preferences.buttonRemap, preferences.swapCrossMoon)

	// NIXANI v28: controller profile (button mapping per controller layout, stick and touchpad options). It only acts on the physical
	// controller; see ControllerProfile.remap. Reloaded when the stream screen resumes so changes made in Settings apply at once.
	@Volatile private var profile = ControllerProfile()
	@Volatile private var profileLayout = ControllerLayout.PLAYSTATION

	// Buttons read from the controller's HID input report by DualSenseEdgeMonitor (Edge back buttons and Fn buttons, Mute button).
	@Volatile private var polledBits = 0
	private var edgeLogCount = 0
	private var edgeKeyLogCount = 0

	/** The polled buttons are only read while at least one of them is mapped to something. */
	val pollingNeeded: Boolean get() = profile.needsPolling
	/** The Mute button exists on every DualSense; only the Edge has the extra buttons, so a plain DualSense is polled only for Mute. */
	val pollPlainDualSense: Boolean get() = profile.target(MapSource.MUTE) != null

	fun edgeLog(text: String) = touchLog(text)

	/** The connected physical gamepad (not the on-screen controls, not a touchpad or sensor device), or null. */
	private fun connectedGamepad(): InputDevice? = try
	{
		InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.filter {
			!it.isVirtual && SystemInput.gameController(it.sources)
		}.let { devices -> devices.firstOrNull { it.id == activeDeviceId } ?: devices.firstOrNull() }
	}
	catch(_: Throwable) { null }

	/** Picks the layout of the connected controller (else the one chosen in Settings) and loads its saved profile. */
	fun reloadProfile(log: Boolean = true)
	{
		val device = connectedGamepad()
		val layout = device?.let { ControllerLayout.detect(it.vendorId, it.productId, it.name) }
			?: ControllerLayout.parse(preferences.controllerLayout) ?: ControllerLayout.PLAYSTATION
		profileLayout = layout
		profile = ControllerProfile.parse(preferences.controllerProfile(layout))
		if(log)
			touchLog("Button mapping: controller " + (device?.name ?: "none") + ", layout " + layout + ", " + profile.remappedCount + " remapped, " +
			"swap sticks=" + profile.swapSticks + ", flip Y L/R=" + profile.flipLeftY + "/" + profile.flipRightY +
			", dead zone L/R=" + profile.deadZoneLeft + "/" + profile.deadZoneRight + "%, sensitivity L/R=" + profile.sensitivityLeft + "/" + profile.sensitivityRight + "%, touchpad press only=" + profile.touchpadPressOnly +
			(if(profile.remappedCount > 0) " [" + profile.serialize() + "]" else ""))
	}

	/**
	 * NIXANI v29: the mapping sheet inside the stream saved a change. The profile is recomputed at once (no resume needed); the mapping is a
	 * pure function of the current physical state, so a button held during the change simply follows the new mapping and releases normally.
	 */
	fun profileChanged(what: String)
	{
		reloadProfile(log = false)
		touchLog("Button mapping: " + what + " (in stream, active layout " + profileLayout + ")")
		controllerStateUpdated()
	}

	/** Called from the monitor thread whenever the set of pressed polled buttons (Edge extras, Mute) changes. */
	@Synchronized
	fun onEdgeButtons(bits: Int)
	{
		if(!pipRouting.allowsGameplay || (bits != 0 && isolatingController())) return
		if(bits == polledBits)
			return
		if(bits != 0)
			onControllerButton?.invoke()
		val before = polledBits
		polledBits = bits
		if(edgeLogCount < EDGE_LOG_LIMIT)
		{
			val changed = bits xor before
			for(source in MapSource.entries)
				if(source.isPolled && changed and source.polledBit != 0)
				{
					edgeLogCount++
					touchLog((if(source.isEdgeOnly) "DualSense Edge: " else "DualSense: ") + source.name + (if(bits and source.polledBit != 0) " press" else " release") +
						" -> " + (profile.target(source)?.name ?: "Nothing"))
				}
		}
		controllerStateUpdated()
	}

	/** Logs, once per session, whether an Edge is connected. */
	private fun logEdgePresence()
	{
		val edge = DualSenseEdgeMonitor.findEdgeDevice()
		touchLog("DualSense Edge: " + (if(edge != null) "detected '" + edge.name + "'" else "not connected") + "; back buttons / Fn / Mute mapped: " +
			(MapSource.entries.filter { it.isPolled && profile.target(it) != null }.joinToString(", ") { it.name + "->" + profile.target(it)?.name }.ifEmpty { "none (all Nothing)" }))
	}

	// DUALPLAY: sensores del propio control (SPIKE E: Android expone "<control> Motion Sensors" del DualSense con
	// InputDevice.getSensorManager, a ~87 Hz por Bluetooth). Acelerómetro en m/s² y giroscopio en rad/s, con ejes ya en la
	// convención de la PS5 (en reposo plano la gravedad cae en +Y); la orientación sale del filtro de Madgwick de la lib.
	@Volatile private var usingControllerSensors = false
	private val orientationTracker = OrientationTracker()
	private val lastAccelG = FloatArray(3)

	private fun findControllerSensorManager(): SensorManager? =
		InputDevice.getDeviceIds().toList()
			.mapNotNull { InputDevice.getDevice(it) }
			.firstOrNull { it.vendorId == VENDOR_SONY && it.sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null && it.sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null }
			?.sensorManager

	private val controllerAccelTiming = com.hdrdualcontroller.app.dualsense.ControllerTimingWindow()
    private val controllerGyroTiming = com.hdrdualcontroller.app.dualsense.ControllerTimingWindow()
	private val controllerSensorListener = object: SensorEventListener {
		override fun onSensorChanged(event: SensorEvent)
		{
			when(event.sensor.type)
			{
				Sensor.TYPE_ACCELEROMETER -> {
                    controllerAccelTiming.record(event.timestamp)
                    com.hdrdualcontroller.app.dualsense.AndroidInputRateDiagnostics.sensors.record(false, event.timestamp)
                    for(i in 0..2) lastAccelG[i] = event.values[i] / SensorManager.GRAVITY_EARTH
                }
				Sensor.TYPE_GYROSCOPE -> {
					controllerGyroTiming.record(event.timestamp)
                    com.hdrdualcontroller.app.dualsense.BtInputHealth.noteSensor()
                    com.hdrdualcontroller.app.dualsense.AndroidInputRateDiagnostics.sensors.record(true, event.timestamp)
					// El giroscopio marca el ritmo: cada muestra de giro actualiza el filtro con el último acelerómetro.
					orientationTracker.update(
						event.values[0], event.values[1], event.values[2],
						lastAccelG[0], lastAccelG[1], lastAccelG[2], event.timestamp / 1000)
					sensorControllerState.run {
						gyroX = orientationTracker.gyroX; gyroY = orientationTracker.gyroY; gyroZ = orientationTracker.gyroZ
						accelX = orientationTracker.accelX; accelY = orientationTracker.accelY; accelZ = orientationTracker.accelZ
						orientX = orientationTracker.orientX; orientY = orientationTracker.orientY
						orientZ = orientationTracker.orientZ; orientW = orientationTracker.orientW
					}
					sensorStateUpdated()
				}
			}
		}

		override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
	}

	private val sensorEventListener = object: SensorEventListener {
		override fun onSensorChanged(event: SensorEvent)
		{
			when(event.sensor.type)
			{
				Sensor.TYPE_ACCELEROMETER -> {
					sensorControllerState.accelX = event.values[1] / SensorManager.GRAVITY_EARTH
					sensorControllerState.accelY = event.values[2] / SensorManager.GRAVITY_EARTH
					sensorControllerState.accelZ = event.values[0] / SensorManager.GRAVITY_EARTH
				}
				Sensor.TYPE_GYROSCOPE -> {
					sensorControllerState.gyroX = event.values[1]
					sensorControllerState.gyroY = event.values[2]
					sensorControllerState.gyroZ = event.values[0]
				}
				Sensor.TYPE_ROTATION_VECTOR -> {
					val q = floatArrayOf(0f, 0f, 0f, 0f)
					SensorManager.getQuaternionFromVector(q, event.values)
					sensorControllerState.orientX = q[2]
					sensorControllerState.orientY = q[3]
					sensorControllerState.orientZ = q[1]
					sensorControllerState.orientW = q[0]
				}
				else -> return
			}
			sensorStateUpdated()
		}

		override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
	}

	private val motionLifecycleObserver = object: LifecycleObserver {
		@OnLifecycleEvent(Lifecycle.Event.ON_RESUME)
		fun onResume()
		{
			val samplingPeriodUs = 4000
			val controllerSensors = findControllerSensorManager()
			if(controllerSensors != null)
			{
				usingControllerSensors = true
				Log.i("DualPlay", "Movimiento: sensores del control")
				listOfNotNull(
					controllerSensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER),
					controllerSensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
				).forEach {
                    val ok = controllerSensors.registerListener(controllerSensorListener, it, SensorManager.SENSOR_DELAY_FASTEST, 0)
                    touchLog("Controller sensor " + it.type + ": fastest unbatched requested, accepted=" + ok + "; actual samples measured separately")
                }
				return
			}
			usingControllerSensors = false
			Log.i("DualPlay", "Movimiento: sensores del teléfono")
			val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
			listOfNotNull(
				sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER),
				sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE),
				sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
			).forEach {
				sensorManager.registerListener(sensorEventListener, it, samplingPeriodUs)
			}
		}

		@OnLifecycleEvent(Lifecycle.Event.ON_PAUSE)
		fun onPause()
		{
			val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
			sensorManager.unregisterListener(sensorEventListener)
			findControllerSensorManager()?.unregisterListener(controllerSensorListener)
		}
	}

	fun observe(lifecycleOwner: LifecycleOwner)
	{
		if(preferences.motionEnabled)
			lifecycleOwner.lifecycle.addObserver(motionLifecycleObserver)
	}

	@Synchronized
	private fun controllerStateUpdated()
	{
		cancelAnalog()
		// NIXANI v31: while the in-stream mapping sheet is open nothing reaches the session (the physical state is still tracked
		// for the live highlight).
		if(!pipRouting.allowsGameplay || gameInputSuppressed || autoPaused)
		{
			statesSuppressed++
			return
		}
		statesSent++
		controllerStateChangedCallback?.let { it(controllerState) }
	}

	// ---- NIXANI v37: auto-pause ----

	/** True while auto-pause holds the stream: the console receives no controller input from this app (except the one OPTIONS tap at the start). */
	@Volatile var autoPaused = false
		private set
	/** Any controller button went down (key event, HID report or Edge button). Called on any thread; the stream screen uses it to resume. */
	var onControllerButton: (() -> Unit)? = null
	@Volatile private var controllerSeen = false
	@Volatile private var activeDescriptor: String? = null
	@Volatile var activeDeviceId = -1
		private set
	private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

	/** A real controller (gamepad / joystick source) produced an event: it is "the active controller" whose disappearance pauses the stream. */
	private fun noteController(device: InputDevice?, source: Int)
	{
		controllerSeen = true
		if(device == null || device.isVirtual || !(SystemInput.gameController(source) || SystemInput.gameController(device.sources)) || device.id == activeDeviceId)
			return
		activeDeviceId = device.id
		hidMotionReleaseMs = 0L; hidKeyReleaseMs = 0L; lastKeySampleMs = 0L
		activeDescriptor = device.descriptor
	}

	/** Android may assign a different device ID on Bluetooth reconnect. Never keep its old buttons or axes. */
	@Synchronized
    fun onControllerDeviceRemoved(deviceId: Int) {
		if(deviceId != activeDeviceId) return
        menuHidGate.capture(null); menuMotionGate.capture(null)
		activeDeviceId = -1 // keep descriptor so auto-pause can recognize the same pad on return
		keyControllerState.buttons = 0U
		keyControllerState.l2State = 0U
		keyControllerState.r2State = 0U
		motionControllerState.buttons = 0U
		synchronized(hatByDevice) { hatByDevice.clear() }
		polledBits = 0
		hidLatest = null
		lastHidSnapshotAt = 0L
		lastHidKey = null
		hidState = null
		onHidTouchpad(null)
		clearEventAnalog("controller removed")
		watchdogReset()
		touchLog("Controller input: active Android device removed; physical state cleared")
	}

	fun onControllerDeviceAvailable(device: InputDevice, reason: String) {
		if(device.isVirtual || !SystemInput.gameController(device.sources)) return
		val returning = activeDescriptor == device.descriptor && activeDeviceId != device.id
		val wasUnassigned = activeDeviceId == -1
		if(returning || wasUnassigned) {
			activeDeviceId = device.id
			activeDescriptor = device.descriptor
			controllerSeen = true
		}
		reloadProfile(log = false)
		if(!gameInputSuppressed && !autoPaused && (returning || wasUnassigned)) armControllerStartup(reason)
		touchLog("Controller input: " + reason + " id=" + device.id + " sources=0x" + Integer.toHexString(device.sources) +
			", returning=" + returning + ", layout=" + profileLayout)
	}

	/** A controller is attached (the active one, when known); true while no controller has been used in this session. */
	fun controllerPresent(): Boolean
	{
		if(!controllerSeen)
			return true
		val d = activeDescriptor ?: return true
		return InputDevice.getDeviceIds().any { id ->
			val dev = InputDevice.getDevice(id)
			dev != null && dev.descriptor == d && SystemInput.gameController(dev.sources)
		}
	}

	/**
	 * Pause: everything held is released and a neutral state goes to the console now; optionally OPTIONS is tapped once (100 ms down, then
	 * up) so the game pauses; after that nothing reaches the console. Resume: held buttons and triggers are cleared (a press that is
	 * still down must not leak into the game), OPTIONS is never pressed.
	 */
	@Synchronized
	fun setAutoPaused(on: Boolean, tapOptions: Boolean, reason: String)
	{
		if(on == autoPaused)
			return
		lastMotionDevice = -1
		cancelAnalog()
		if(on)
		{
			releaseAll("auto-pause: " + reason) // sends the neutral state
			if(tapOptions && pipRouting.allowsGameplay)
			{
				val cb = controllerStateChangedCallback
				if(cb != null)
				{
					cb(ControllerState().also { it.buttons = ControllerState.BUTTON_OPTIONS })
					mainHandler.postDelayed({ controllerStateChangedCallback?.invoke(ControllerState()) }, 100)
				}
			}
			autoPaused = true
			watchdogReset()
			touchLog("Background: auto-pause on (" + reason + "): neutral state sent" + (if(tapOptions) ", OPTIONS tapped once" else "") + ", game input held back")
		}
		else
		{
			keyControllerState.buttons = 0U
			keyControllerState.l2State = 0U
			keyControllerState.r2State = 0U
			motionControllerState.buttons = 0U
			motionControllerState.l2State = 0U
			motionControllerState.r2State = 0U
			synchronized(hatByDevice) { hatByDevice.clear() }
			padControllerState.buttons = 0U
			polledBits = 0
			autoPaused = false
			watchdogReset()
			touchLog("Background: auto-pause off (" + reason + "): held buttons cleared, game input on")
			controllerStateUpdated()
		}
	}

	/** True while an in-stream panel owns input; only explicit quick actions may submit a console command. */
    @Volatile var gameInputSuppressed = false
        private set
    private val menuPulse = MenuPulse()
    private val menuHidGate = MenuReleaseGate()
    private val menuMotionGate = MenuReleaseGate()

    @Synchronized
    fun pulseMenuPs(): Boolean {
        if(!gameInputSuppressed || autoPaused || !pipRouting.allowsGameplay) return false
        val cb = controllerStateChangedCallback ?: return false
        val token = menuPulse.begin() ?: return false
        cb(ControllerState(buttons = ControllerState.BUTTON_PS))
        mainHandler.postDelayed({
            synchronized(this) {
                if(menuPulse.finish(token)) controllerStateChangedCallback?.invoke(ControllerState())
            }
        }, 100L)
        return true
    }

    /** Suppress before clearing all sources; a neutral packet cannot be replaced by cached menu navigation. */
    @Synchronized
    fun setGameInputSuppressed(on: Boolean, reason: String) {
        if(on == gameInputSuppressed) return
        cancelAnalog()
        if(on) { menuHidGate.capture(null); menuMotionGate.capture(null) }
        else { menuHidGate.capture(hidLatest); menuMotionGate.capture(motionControllerState) }
        gameInputSuppressed = true
        menuPulse.cancel()
        releaseAll(reason)
        hidState = null
        hidLatest = null
        lastHidKey = null
        synchronized(watchdog) { watchdog.reset(android.os.SystemClock.elapsedRealtime()) }
        if(pipRouting.allowsGameplay) {
            statesSent++
            controllerStateChangedCallback?.invoke(ControllerState())
        }
        gameInputSuppressed = on
        touchLog("Stream options: game input " + (if(on) "OFF" else "ON") + ", neutral state sent if foreground (" + reason + ")")
    }

	@Volatile private var motionEvents = 0
	@Volatile private var keyEvents = 0
	@Volatile private var statesSent = 0
	@Volatile private var statesSuppressed = 0
	private var diagMotion = 0
	private var diagKeys = 0
	private var diagSent = 0
	private var diagSuppressed = 0

	/**
	 * NIXANI v31: called every few seconds by the stream screen. Writes one "DualSense: input" line when anything happened (or a stick
	 * is off-centre): counts of joystick and key events delivered, states sent to or held back from the console, the raw stick,
	 * trigger and button values, where input is routed and which view has focus. A stick that "stops working" shows up as keys
	 * arriving with zero joystick events, or as sticks off-centre with nothing sent.
	 */
	fun logInputState(focus: String)
	{
		val m = motionEvents; val k = keyEvents; val s = statesSent; val sup = statesSuppressed
		val st = motionControllerState
		val offCentre = st.leftX.toInt() != 0 || st.leftY.toInt() != 0 || st.rightX.toInt() != 0 || st.rightY.toInt() != 0
		if(m == diagMotion && k == diagKeys && s == diagSent && sup == diagSuppressed && !offCentre && !pipRouting.feedHid)
			return
		val noJoystick = k > diagKeys && m == diagMotion && !gameInputSuppressed
		touchLog("DualSense: input [5 s] joystick events=" + (m - diagMotion) + ", key events=" + (k - diagKeys) + ", input candidates=" + (s - diagSent) +
			", Android event age at app avg ms=" + (synchronized(androidEventAge) { androidEventAge.averageMs(android.os.SystemClock.uptimeMillis() * 1_000_000L) } ?: "unavailable") + ", controller gyro delivered Hz=" + (controllerGyroTiming.snapshot(android.os.SystemClock.elapsedRealtimeNanos()).rateHz ?: "unavailable") + ", controller accel delivered Hz=" + (controllerAccelTiming.snapshot(android.os.SystemClock.elapsedRealtimeNanos()).rateHz ?: "unavailable") + ", historical samples offered=" + (historicalOffered - diagHistoricalOffered) + ", historical samples processed=" + (historicalSamples - diagHistorical) + ", held back=" + (sup - diagSuppressed) + " | sticks L=(" + st.leftX + "," + st.leftY + ") R=(" + st.rightX + "," + st.rightY + ") L2/R2=" +
			rawPhysical().l2State + "/" + rawPhysical().r2State + " buttons=0x" + Integer.toHexString(rawPhysical().buttons.toInt()) +
			" polled=0x" + Integer.toHexString(polledBits) + " | ownership=" + inputRoute() + ", routing=" + (if(autoPaused) "auto-pause (game input off)" else if(gameInputSuppressed) "mapping sheet (game input off)" else "game") +
			", HID bridge=" + pipRouting.feedHid + ", HID report cached=" + (hidLatest != null) + ", HID report age ms=" +
				(if(lastHidSnapshotAt == 0L) "unavailable" else (android.os.SystemClock.elapsedRealtime() - lastHidSnapshotAt).toString()) + ", configured processing Hz=" + preferences.controllerProcessingHz + ", analog processing ceiling Hz=" + effectiveProcessingHz +
				", observed paced analog dispatch Hz=" + (analogRuns.snapshot(android.os.SystemClock.elapsedRealtimeNanos()).rateHz ?: "unavailable") + ", focus=" + focus + (if(noJoystick) " (WARNING: buttons arrive but no joystick events)" else "") +
			(if(synchronized(watchdog) { watchdog.feeding }) " (HID watchdog: game fed from the HID report, events lost)" else ""))
		diagMotion = m; diagKeys = k; diagSent = s; diagSuppressed = sup; diagHistorical = historicalSamples; diagHistoricalOffered = historicalOffered
	}

	@Synchronized
	fun dispatchKeyEvent(event: KeyEvent): Boolean
	{
		if(!pipRouting.allowsGameplay) return false
		//Log.i("StreamSession", "key event $event")
		if(event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP)
			return false
		keyEvents++
		val controller = isControllerKey(event)
		if(controller)
		{
			noteController(event.device, event.source)
            if(event.device?.vendorId == VENDOR_SONY) com.hdrdualcontroller.app.dualsense.BtInputHealth.noteKey()
			if(event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0)
				onControllerButton?.invoke()
		}

		if(edgeKeyLogCount < EDGE_LOG_LIMIT && event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 &&
			event.device?.let { DualSenseEdge.isEdge(it.vendorId, it.productId, it.name) } == true)
		{
			edgeKeyLogCount++
			touchLog("DualSense Edge: key event " + KeyEvent.keyCodeToString(event.keyCode) + " scanCode=" + event.scanCode + " (" + (if(buttonMapping.resolve(event.keyCode) != null) "mapped" else "unmapped") + ")")
		}

		// DUALPLAY: la tecla se traduce con la tabla de remapeo (ver input/ButtonMapping.kt) en vez de un `when` fijo.
		val target = buttonMapping.resolve(event.keyCode) ?: return false
		val down = event.action == KeyEvent.ACTION_DOWN
        if(controller && event.deviceId == activeDeviceId) {
            if(target.analogTrigger != 0 && event.eventTime <= hidKeyReleaseMs && hidKeyReleaseMs > 0) return true
            lastKeySampleMs = maxOf(lastKeySampleMs, event.eventTime)
        }
		if(com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.fnHeld(polledBits))
		{
			val action = com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.actionFor(
				event.keyCode, com.hdrdualcontroller.app.dualsense.EdgeFnShortcuts.load(context))
			if(action != null)
			{
				if(down && event.repeatCount == 0) onFnShortcut?.invoke(action)
				return true
			}
		}
		// NIXANI v31: an auto-repeat never presses: after the state was cleared (focus lost, mapping sheet closed) a button that is
		// still held stays released until it is let go and pressed again.
		if(down && event.repeatCount > 0)
			return true
		val before = keyControllerState.buttons
		when(target.analogTrigger)
		{
			1 -> keyControllerState.l2State = if(down) UByte.MAX_VALUE else 0U
			2 -> keyControllerState.r2State = if(down) UByte.MAX_VALUE else 0U
			else -> keyControllerState.buttons = keyControllerState.buttons.let { if(down) it or target.mask else it and target.mask.inv() }
		}

		if(controller && !gameInputSuppressed && !autoPaused &&
			(SystemInput.gameController(event.source) || SystemInput.gameController(event.device?.sources ?: 0) ||
			 KeyEvent.isGamepadButton(event.keyCode) || isDualSenseTouchpadDevice(event.device))) {
			noteRealEvent()
			// A release from a key pressed in the launcher is not evidence of a recovered key path.
			if(down && target.analogTrigger == 0) confirmPipAndroidEvent(PipInputRouting.Event.KEY, event.device)
			if(down && event.repeatCount == 0) observeRecovery(ControllerRecoveryProbe.Route.ANDROID, true)
		}

		if(target.mask and DPadMath.ALL_MASK != 0U && (down && event.repeatCount == 0 || !down || before != keyControllerState.buttons))
			dpadLog((if(down) "press" else "release") + " key " + KeyEvent.keyCodeToString(event.keyCode) + " repeat=" + event.repeatCount + " (" + (event.device?.name ?: "?") + ")")
		// NIXANI v26: Android auto-repeats a held key (ACTION_DOWN with repeatCount > 0). The bit is already set, so a repeat is
		// not a new press and is not sent again.
		if(down && event.repeatCount > 0 && before == keyControllerState.buttons)
			return true

		controllerStateUpdated()
		return true
	}

	/**
	 * DUALPLAY: touchpad del DualSense. Con la captura de puntero activa, Android entrega el touchpad como SOURCE_TOUCHPAD
	 * con la posición ABSOLUTA de cada dedo (View.requestPointerCapture) y deja de dibujar el cursor. La posición se
	 * escala del rango del dispositivo a la del touchpad de PlayStation (1920x942) y el clic va en buttonState.
	 */
	@Synchronized
	fun onCapturedPointerEvent(event: MotionEvent): Boolean
	{
		if(!pipRouting.allowsGameplay) return false
		if(event.actionMasked != MotionEvent.ACTION_MOVE) // las posiciones llegan a ~100 Hz: solo se registran los cambios de dedo/botón
			Log.i("DualPlay", "Touchpad (puntero capturado): acción=${MotionEvent.actionToString(event.action)} fuente=0x%x dedos=${event.pointerCount} botones=${event.buttonState} x=%.0f y=%.0f".format(event.source, event.x, event.y))
		// NIXANI v37: over Bluetooth the DualSense touchpad can show up as a mouse (SOURCE_MOUSE) or a touchpad; both are accepted when the device is a DualSense (Edge).
		val fromPad = event.isFromSource(InputDevice.SOURCE_TOUCHPAD)
		val fromMouse = !fromPad && event.isFromSource(InputDevice.SOURCE_MOUSE) && isDualSenseTouchpadDevice(event.device)
		if(!fromPad && !fromMouse)
			return false
		if(!capturedPathLogged)
		{
			capturedPathLogged = true
			touchLog("DualSense: touchpad path: captured pointer events from '" + (event.device?.name ?: "?") + "' (source " + (if(fromPad) "touchpad" else "mouse") + ")")
		}
		if(fromMouse)
			return onCapturedMouseEvent(event)
		val xRange = event.device?.getMotionRange(MotionEvent.AXIS_X, InputDevice.SOURCE_TOUCHPAD)
		val yRange = event.device?.getMotionRange(MotionEvent.AXIS_Y, InputDevice.SOURCE_TOUCHPAD)
		fun scale(value: Float, min: Float, max: Float, size: UShort): UShort
		{
			val span = max - min
			val f = if(span > 0f) ((value - min) / span).coerceIn(0f, 1f) else 0f
			return (f * (size.toInt() - 1)).toInt().toUShort()
		}
		fun posX(index: Int) = scale(event.getX(index), xRange?.min ?: 0f, xRange?.max ?: ControllerState.TOUCHPAD_WIDTH.toFloat(), ControllerState.TOUCHPAD_WIDTH)
		fun posY(index: Int): UShort {
			// DualSense HID Y is 0..1079. Some Android touchpad ranges already stop at 941.
			// Use the device range when it is present; otherwise use the HID maximum, then map into 0..941.
			val min = yRange?.min ?: 0f
			val max = yRange?.max ?: DualSenseEdge.TOUCH_RAW_MAX_Y.toFloat()
			return scale(event.getY(index), min, max, ControllerState.TOUCHPAD_HEIGHT)
		}

		when(event.actionMasked)
		{
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
				val index = event.actionIndex
				padControllerState.startTouch(posX(index), posY(index))?.let { padTouchIds[event.getPointerId(index)] = it }
			}
			MotionEvent.ACTION_MOVE -> {
				for(index in 0 until event.pointerCount)
					padTouchIds[event.getPointerId(index)]?.let { padControllerState.setTouchPos(it, posX(index), posY(index)) }
			}
			MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
				padTouchIds.remove(event.getPointerId(event.actionIndex))?.let { padControllerState.stopTouch(it) }
			}
			MotionEvent.ACTION_CANCEL -> {
				padTouchIds.values.forEach { padControllerState.stopTouch(it) }
				padTouchIds.clear()
			}
		}
		val wasDown = padControllerState.buttons and ControllerState.BUTTON_TOUCHPAD != 0U
		padControllerState.buttons =
			if(event.buttonState and MotionEvent.BUTTON_PRIMARY != 0) ControllerState.BUTTON_TOUCHPAD else 0U
		if(!wasDown && padControllerState.buttons != 0U && !capturedTouchLogged)
		{
			capturedTouchLogged = true
			touchLog("DualSense: first touchpad press (captured pointer path)")
		}
		controllerStateUpdated()
		return true
	}

	/** A DualSense / DualSense Edge (or its "... Touchpad" sibling): Sony 0x054C, PID 0x0CE6 / 0x0DF2, or a name with "Wireless Controller" and "Touchpad". */
	/**
	 * NIXANI v37: a key that comes from a game controller (gamepad source, a gamepad button code, or a DualSense / DualSense Edge by name or id).
	 * While the stream window is focused the stream screen consumes all of them, mapped or not, so Android never acts on a controller
	 * key (B/Back closing the screen, the PS / MODE button opening an assistant, Select/Start, the Edge Fn and back buttons).
	 */
	fun isControllerKey(event: KeyEvent): Boolean
	{
		if(SystemInput.gameController(event.source) || SystemInput.gameController(event.device?.sources ?: 0))
			return true
		if(KeyEvent.isGamepadButton(event.keyCode))
			return true
		val d = event.device ?: return false
		return DualSenseEdge.isEdge(d.vendorId, d.productId, d.name ?: "") || isDualSenseTouchpadDevice(d)
	}

	private var consumedLogCount = 0

	/** First few controller keys that no mapping uses and that were swallowed so the system does not see them. */
	fun logConsumedKey(event: KeyEvent)
	{
		if(consumedLogCount >= 12 || event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0)
			return
		consumedLogCount++
		touchLog("Background: controller key " + KeyEvent.keyCodeToString(event.keyCode) + " scanCode=" + event.scanCode + " (" + (event.device?.name ?: "?") +
			") is not mapped: consumed by the stream screen so Android does not act on it")
	}

	private fun isDualSenseTouchpadDevice(device: InputDevice?): Boolean
	{
		if(device == null)
			return false
		val name = device.name ?: ""
		return (device.vendorId == 0x054C && (device.productId == 0x0CE6 || device.productId == 0x0DF2)) ||
			(name.contains("Wireless Controller", ignoreCase = true) && name.contains("Touchpad", ignoreCase = true)) ||
			name.contains("DualSense", ignoreCase = true)
	}

	/**
	 * Captured mouse events from the DualSense touchpad. A mouse only reports relative movement, so finger positions are not taken from it
	 * (they come from the HID report); the primary button is the touchpad click.
	 */
	private fun onCapturedMouseEvent(event: MotionEvent): Boolean
	{
		val pressed = when(event.actionMasked)
		{
			MotionEvent.ACTION_BUTTON_PRESS -> event.actionButton == MotionEvent.BUTTON_PRIMARY || event.buttonState and MotionEvent.BUTTON_PRIMARY != 0
			MotionEvent.ACTION_BUTTON_RELEASE -> event.buttonState and MotionEvent.BUTTON_PRIMARY != 0 && event.actionButton != MotionEvent.BUTTON_PRIMARY
			MotionEvent.ACTION_CANCEL -> false
			else -> event.buttonState and MotionEvent.BUTTON_PRIMARY != 0
		}
		val wasDown = padControllerState.buttons and ControllerState.BUTTON_TOUCHPAD != 0U
		padControllerState.buttons = if(pressed) ControllerState.BUTTON_TOUCHPAD else 0U
		if(pressed && !wasDown && !capturedTouchLogged)
		{
			capturedTouchLogged = true
			touchLog("DualSense: first touchpad press (captured mouse path)")
		}
		controllerStateUpdated()
		return true
	}

	@Synchronized
	fun onGenericMotionEvent(event: MotionEvent): Boolean
	{
		if(!pipRouting.allowsGameplay) return false
		if(event.source and InputDevice.SOURCE_CLASS_JOYSTICK != InputDevice.SOURCE_CLASS_JOYSTICK || event.actionMasked != MotionEvent.ACTION_MOVE)
			return false
		motionEvents++
		historicalOffered += event.historySize
		recordAndroidAge(event.eventTime)
		noteController(event.device, event.source)
        if(event.eventTime <= hidMotionReleaseMs && hidMotionReleaseMs > 0) return true
		// Consume only recent real samples, keeping the current sample last.
		// Never replay history into a paused or recovering route.
		if (lastMotionDevice != event.deviceId) {
			lastMotionDevice = event.deviceId
			lastMotionSampleMs = event.eventTime // first event after device/ownership change: current only
		}
		if (!gameInputSuppressed && !autoPaused && !recoveryProbe.analogConservative(android.os.SystemClock.elapsedRealtime()) && !pipRouting.feedHid &&
			!synchronized(watchdog) { watchdog.feeding }) {
			for (i in ControllerProcessingPolicy.historyStart(event.historySize) until event.historySize) {
				val stamp = event.getHistoricalEventTime(i)
				if (stamp > maxOf(lastMotionSampleMs, hidMotionReleaseMs) && ControllerProcessingPolicy.recentHistory(stamp, event.eventTime,
						android.os.SystemClock.uptimeMillis())) {
					historicalSamples++
					lastMotionSampleMs = stamp
					com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.withSourceEvent(stamp) { applyMotionSample(event, i) }
				}
			}
		}
		lastMotionSampleMs = maxOf(lastMotionSampleMs, event.eventTime)
		com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.withSourceEvent(event.eventTime) { applyMotionSample(event, -1) }
		return true
	}

	private fun applyMotionSample(event: MotionEvent, history: Int) {
		fun axis(id: Int): Float = if (history < 0) event.getAxisValue(id) else event.getHistoricalAxisValue(id, history)
		val wasMoving = hasMeaningfulAxes()
		val oldL2 = motionControllerState.l2State
		val oldR2 = motionControllerState.r2State
		fun Float.signedAxis() = (this.coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort()
		fun Float.unsignedAxis() = (this.coerceIn(0f, 1f) * UByte.MAX_VALUE.toFloat()).toInt().toUByte()
		motionControllerState.leftX = axis(MotionEvent.AXIS_X).signedAxis()
		motionControllerState.leftY = axis(MotionEvent.AXIS_Y).signedAxis()
		motionControllerState.rightX = axis(MotionEvent.AXIS_Z).signedAxis()
		motionControllerState.rightY = axis(MotionEvent.AXIS_RZ).signedAxis()
		motionControllerState.l2State = axis(MotionEvent.AXIS_LTRIGGER).unsignedAxis()
		motionControllerState.r2State = axis(MotionEvent.AXIS_RTRIGGER).unsignedAxis()
		// NIXANI v26: the hat is tracked per input device. Before, every joystick event rewrote the one shared D-pad bits, so a
		// second device (or a second report stream of the same controller) reporting "hat centred" could release, and a
		// device that stopped reporting while held could latch, the D-pad of another.
		val dpadX = axis(MotionEvent.AXIS_HAT_X)
		val dpadY = axis(MotionEvent.AXIS_HAT_Y)
		var dpadButtons = DPadMath.hatButtons(dpadX, dpadY)
        if(!gameInputSuppressed) {
            val filtered = menuMotionGate.filter(motionControllerState.copy(buttons = dpadButtons))
            dpadButtons = filtered.buttons
            motionControllerState.leftX = filtered.leftX; motionControllerState.leftY = filtered.leftY
            motionControllerState.rightX = filtered.rightX; motionControllerState.rightY = filtered.rightY
            motionControllerState.l2State = filtered.l2State; motionControllerState.r2State = filtered.r2State
        }
		val hatBefore = synchronized(hatByDevice)
		{
			val old = hatByDevice[event.deviceId] ?: 0U
			if(dpadButtons == 0U) hatByDevice.remove(event.deviceId) else hatByDevice[event.deviceId] = dpadButtons
			old
		}
		if(hatBefore != dpadButtons)
			dpadLog((if(dpadButtons != 0U) "press" else "release") + " hat x=" + dpadX + " y=" + dpadY + " (" + (event.device?.name ?: "?") + ")")
		motionControllerState.buttons = motionControllerState.buttons and DPadMath.ALL_MASK.inv() or synchronized(hatByDevice) { hatByDevice.values.fold(0U) { a, b -> a or b } }
		// Neutral noise must not clear the HID watchdog. A real axis movement or
		// transition back to neutral is evidence; a D-pad hat is not analog proof.
		val moving = hasMeaningfulAxes()
        if(history < 0 && event.device?.vendorId == VENDOR_SONY) com.hdrdualcontroller.app.dualsense.BtInputHealth.noteMotion(moving)
		if(!gameInputSuppressed && !autoPaused) {
			if(moving || wasMoving || hatBefore != dpadButtons) noteRealEvent()
			if(moving) confirmPipAndroidEvent(PipInputRouting.Event.MOTION, event.device)
			if(moving || hatBefore != dpadButtons) observeRecovery(ControllerRecoveryProbe.Route.ANDROID, true)
		}
		// Never coalesce D-pad transitions or trigger/axis release edges.
		if(hatBefore != dpadButtons || moving != wasMoving || (oldL2 == 0.toUByte()) != (motionControllerState.l2State == 0.toUByte()) || (oldR2 == 0.toUByte()) != (motionControllerState.r2State == 0.toUByte())) {
			cancelAnalog()
			controllerStateUpdated()
		} else if(history < 0) queueAnalog(true) // the current event carries the latest analog state; history still preserves edges
	}

	private fun hasMeaningfulAxes(): Boolean = motionControllerState.l2State.toInt() > 8 ||
		motionControllerState.r2State.toInt() > 8 || !InputWatchdog.centred(motionControllerState.leftX.toInt(),
			motionControllerState.leftY.toInt(), motionControllerState.rightX.toInt(), motionControllerState.rightY.toInt())

	private val hatByDevice = HashMap<Int, UInt>()

	private companion object
	{
		const val RELEASE_LOG_LIMIT = 4
		const val LONG_HOLD_MS = 1500L
		const val DPAD_LOG_LIMIT = 12
		const val EDGE_LOG_LIMIT = 12
		const val VENDOR_SONY = 0x054c
	}
}

