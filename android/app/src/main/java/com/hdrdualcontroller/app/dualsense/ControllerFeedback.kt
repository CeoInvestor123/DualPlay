// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.hdrdualcontroller.app.R
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * NIXANI: DualSense feedback router for a stream session (replaces the direct use of TriggerFeedback).
 *
 * Routes, in order:
 *  1. BLUETOOTH: output reports through BluetoothHidHost.sendData (existing DualPlay path): adaptive triggers, rumble
 *     from the PS5 haptics, and HD haptics (0x32/0x39) when enabled.
 *  2. USB: if the controller is on a cable, output report 0x02 by SET_REPORT without claiming the interface
 *     (triggers + rumble). Asks for USB permission once. Only used if the probe is accepted.
 *  3. VIBRATOR: controller motors via InputDevice VibratorManager (or the phone if "Rumble" is on): rumble and haptics
 *     as amplitude only; trigger effects can't be expressed and are dropped.
 * 2 and 3 only run when the fallback setting is on. Every decision goes to the session log with a "DualSense:" prefix.
 */
class ControllerFeedback(
    context: Context,
    private val hdHaptics: Boolean,
    private val hdGain: Float,
    private val hdControllerBuffer: Int,
    private val hdSingleBlock: Boolean,
    private val fallbackEnabled: Boolean,
    private val allowPhoneVibration: Boolean,
    private val intensity: FeedbackIntensity,
    /** "Rumble from haptics" amount, 0..1 (0 = off). */
    private val hapticsBoost: Float,
    /** Read at every trigger event and whenever the setting changes, so the Settings screen applies live. */
    private val triggerSettings: () -> TriggerSettings,
    private val sessionLog: (String) -> Unit,
    /** NIXANI lightbar: false when the DualSense features are off in Settings: only lightbar colours are sent, triggers/rumble/haptics are ignored. */
    private val effectsEnabled: Boolean = true,
    private val privateTraceLog: ((String) -> Unit)? = null
)
{
    private enum class Route { NONE, BLUETOOTH, USB, VIBRATOR }

    /** rumble = heavy (left) motor, rumbleLight = light (right) motor; both 0..255 before shaping. */
    private class Pending(val triggers: TriggerEffects?, val rumble: Int?, val rumbleLight: Int?, val classicEvent: Int? = null) {
        val stop get() = rumble == 0 && rumbleLight == 0
    }

    private val appContext = context.applicationContext
    private val sender = DualSenseBluetoothSender(appContext)
    private val usbOut = DualSenseUsbOutput(appContext) { log(it) }
    private val executor = Executors.newSingleThreadScheduledExecutor { Thread(it, "DualSenseOutput").also { t -> t.isDaemon = true } }
    private val pending = AtomicReference<Pending?>(null)
    private val urgentStop = AtomicReference<Pending?>(null)
    private val emulatedMotors = EmulatedMotorQueue()
    private val emulatedQueueCleared = java.util.concurrent.atomic.AtomicLong()
    private val deferredClassic = AtomicReference<Pending?>(null)
    private val lastClassic = AtomicReference<Pending?>(null)
    private val classicDeferredCount = java.util.concurrent.atomic.AtomicLong()
    private val emulatedSuppressed = java.util.concurrent.atomic.AtomicLong()
    private fun hasPending() = urgentStop.get() != null || pending.get() != null ||
        deferredClassic.get() != null || emulatedMotors.hasPending()
    @Volatile private var route = Route.NONE
    @Volatile private var closed = false
    @Volatile private var hdStreamer: HdHapticsStreamer? = null
    private val hdSessionTotals = HdHapticsSessionTotals()
    private val drainScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
    private var lastBluetoothOpenAttempt = 0L
    private val lightbarRetryPending = java.util.concurrent.atomic.AtomicBoolean(false)
    @Volatile private var lastMuteLed: Boolean? = null
    private val muteLedExecutor = java.util.concurrent.ScheduledThreadPoolExecutor(1) { task -> Thread(task, "DualSenseMuteLed").apply { isDaemon = true } }
    private var vibrator: ControllerVibrator? = null
    private var usbFailures = 0

    // counters for the summary line
    private var triggerEvents = 0
    private var triggerSent = 0
    private var triggerFailed = 0
    private var triggerDropped = 0
    private var rumbleUpdates = 0
    private var hapticFrames = 0L
    private var hapticSamples = 0L
    private var hapticToStreamer = 0L
    private var hapticFallback = 0L
    private var hapticSuppressed = 0L
    private var hapticMalformed = 0L
    private val emulatedHapticEvents = java.util.concurrent.atomic.AtomicLong()
    private var firstTriggerLogged = false
    private var firstRumbleLogged = false
    private var firstFrameLogged = false
    private var droppedLogged = false
    @Volatile private var btGoneLogged = false
    private var classicRumbleEvents = 0
    @Volatile private var classicOwnsOutput = false
    private var lastVibrationDevice: String? = null
    private var lastVibrationV2: Boolean? = null
    private var rumblePeakIn = 0
    private var rumblePeakOut = 0
    private var rumbleStatsAt = 0L

    // adaptive trigger tuning (TriggerTuning): the PS5's own Trigger / Vibration Intensity and the last effect the game asked for
    @Volatile private var ps5Trigger = Ps5Intensity.STRONG
    @Volatile private var ps5Haptic = Ps5Intensity.STRONG
    private val lastTriggers = AtomicReference<TriggerEffects?>(null)
    private var triggerLogs = 0
    private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == appContext.getString(R.string.preferences_trigger_strength_key) || key == appContext.getString(R.string.preferences_trigger_follow_ps5_key))
        {
            log("DualSense: trigger setting changed: strength " + triggerSettings().strengthPercent + "%, follow PS5 intensity " + triggerSettings().followPs5)
            applyVibrationScale()
            reapplyTriggers()
        }
    }

    init
    {
        sender.logger = { log("DualSense: Bluetooth output: " + it) }
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(appContext).registerOnSharedPreferenceChangeListener(prefsListener)
        executor.execute { setup() }
        executor.scheduleWithFixedDelay({ if (!closed) runCatching { recoverBluetoothOutput() }.onFailure { log("DualSense: Bluetooth recovery check failed: " + it.javaClass.simpleName) } }, 3, 3, TimeUnit.SECONDS)
    }

    /** PS5 vibration factor (Settings: follow the PS5's intensity). 1 = unchanged. */
    private fun vibrationFactor(): Float = if (triggerSettings().followPs5) ps5Haptic.factor else 1f

    private fun hdVibrationFactor() = if (intensity == FeedbackIntensity.MEDIUM && vibrationFactor() != 0f) 1f else vibrationFactor()
    private fun applyVibrationScale() {
        hdStreamer?.gainScale = hdVibrationFactor()
        log("DualSense: effective HD strength_percent=${hdGain * intensity.hdGain * hdVibrationFactor() * 100}")
    }
    private fun hdBoost() = hapticsBoost.coerceIn(0f, 1f)

    /** Sends the last effect the game asked for again, with the current settings (a held resistance stays until the game changes it). */
    private fun reapplyTriggers()
    {
        val last = lastTriggers.get() ?: return
        pending.updateAndGet { Pending(last, it?.rumble, it?.rumbleLight, it?.classicEvent) }
        submit()
    }

    /**
     * The console reports its own Vibration (trigger = false) and Adaptive Trigger (true) Intensity settings: 0 Off, 1 Strong, 2 Medium,
     * 3 Weak. With "follow the PS5" on, triggers and vibration are scaled the same way (Off = nothing).
     */
    fun onPs5Intensity(trigger: Boolean, level: Int)
    {
        val value = Ps5Intensity.fromChiaki(level)
        log("DualSense: PS5 " + (if (trigger) "adaptive trigger" else "vibration") + " intensity = " + value.name.lowercase() +
            " (factor x" + value.factor + ", " + (if (triggerSettings().followPs5) "followed" else "ignored: follow-PS5 setting is off") + ")")
        if (trigger) { ps5Trigger = value; reapplyTriggers() } else { ps5Haptic = value; applyVibrationScale() }
    }

    private fun log(text: String)
    {
        Log.i(TAG, text)
        try { sessionLog(text) } catch (_: Throwable) {}
    }

    private fun setup()
    {
        log("DualSense: feedback starting (device " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + " / SDK " + Build.VERSION.SDK_INT +
            ", hdHaptics=" + hdHaptics + ", fallback=" + fallbackEnabled + ", phoneVibration=" + allowPhoneVibration + ")")
        log("DualSense: intensity=" + intensity.label() + " (rumble gain x" + intensity.rumbleGain + ", curve ^" + intensity.exponent + ", floor " + intensity.floor +
            "/255, HD haptics gain x" + intensity.hdGain + " on top of the " + "%.0f".format(hdGain * 100) + "% setting, compatible vibration, " +
            "rumble = 2 bands: heavy left motor / light right motor, changed motor reports, zero stops without motor cadence wait)")
        log("DualSense: effective HD settings: enabled=$hdHaptics strength_percent=${hdGain * intensity.hdGain * 100} enhancement_percent=${hdBoost() * 100} " +
            "classic_phone_rumble=$allowPhoneVibration adaptive_triggers=$effectsEnabled small_packets=$hdSingleBlock report=0x32 blocks=${if(hdSingleBlock) 1 else 2} controller_delay=$hdControllerBuffer " +
            "prefill_ms=${HdPcmBuffer.prefillFrames(if(hdSingleBlock) 32 else 64) / 3.0} queue_limit_ms=${HdPcmBuffer.MAX_QUEUE_FRAMES / 3.0}; no tone, low-pass or compression; classic rumble only outside PCM")
        if (!hdHaptics)
            log("DualSense: HD haptics disabled in session configuration; classic rumble is not proof of HD transport")
        val opened = sender.open()
        val bt = if (opened) sender.connectedController() else null
        if (bt != null)
        {
            useBluetooth()
            log("DualSense: route=BLUETOOTH (controller '" + safeName(bt) + "' connected as HID input; triggers + " + (if (hdHaptics) "HD haptics" else "rumble from haptics") + ")")
            return
        }
        log(if (opened) "DualSense: Bluetooth HID host proxy OK, but no DualSense is connected over Bluetooth as an input device"
            else "DualSense: Bluetooth output unavailable (reason logged above)")
        fallback("no Bluetooth output")
    }

    /** Output recovery is independent of input focus and never reconnects the Android device itself. */
    private fun useBluetooth() {
        vibrator?.stop()
        vibrator = null
        if (route == Route.USB) usbOut.close()
        if (hdHaptics && hdStreamer == null) {
            emulatedQueueCleared.addAndGet(emulatedMotors.clear().toLong())
            hdStreamer = HdHapticsStreamer(sender, sender::nextSequence, hdGain * intensity.hdGain, hdControllerBuffer, hdSingleBlock,
                hdBoost(), hdSessionTotals) { log(it) }.also {
                it.gainScale = hdVibrationFactor()
                it.setMenuMuted(menuHapticsMuted)
                if(android.os.SystemClock.elapsedRealtime() < hapticsIsolatedUntil) it.discardBufferedFrames()
            }
        }
        route = Route.BLUETOOTH
        rumbleDedupe.reset()
        lastVibrationDevice = null; lastVibrationV2 = null
        nextMotorMs = 0L
        btGoneLogged = false
    }

    private fun recoverBluetoothOutput() {
        if (route == Route.BLUETOOTH && sender.available) {
            val connected = sender.connectedController()
            if (connected != null && !btGoneLogged) return
            if (connected == null && sender.available) {
                if (!btGoneLogged) log("DualSense: Bluetooth output device absent; waiting for reattach")
                btGoneLogged = true
                hdStreamer?.close()
                hdStreamer = null
                return
            }
        }
        if (!sender.available) {
            val now = android.os.SystemClock.elapsedRealtime()
            if (now - lastBluetoothOpenAttempt < 10000L && lastBluetoothOpenAttempt != 0L) return
            lastBluetoothOpenAttempt = now
            hdStreamer?.close()
            hdStreamer = null
            sender.close()
            if (!sender.open()) return
        }
        val bt = sender.connectedController() ?: return
        if (closed) return
        useBluetooth()
        log("DualSense: Bluetooth output recovered; restoring trigger, lightbar and mute state")
        lightbar?.let { lightbarDirty.set(true); drainLightbar() }
        lastMuteLed?.let { sendAux(bt) { seq -> OutputReportBuilder.muteLedBluetooth(it, seq) } }
        if (effectsEnabled) {
            reapplyTriggers()
            if(!hapticsIsolated()) lastClassic.get()?.let {
                if(hdStreamer == null) enqueueRumble(it.rumble ?: 0, it.rumbleLight ?: 0, it.classicEvent)
                submit()
            }
        }
    }

    /** PiP/fullscreen or a manual recovery can request a check on the existing serial output queue. */
    fun refreshOutput(reason: String) {
        if (closed) return
        try {
            executor.execute {
                if (closed) return@execute
                runCatching {
                    recoverBluetoothOutput()
                    if (effectsEnabled) reapplyTriggers()
                    if (route == Route.BLUETOOTH) {
                        val bt = sender.connectedController()
                        if (bt != null) {
                            lastMuteLed?.let { sendAux(bt) { seq -> OutputReportBuilder.muteLedBluetooth(it, seq) } }
                            lightbar?.let { lightbarDirty.set(true); drainLightbar() }
                        }
                    }
                    log("DualSense: feedback route checked (" + reason + "), route=" + route)
                }.onFailure { log("DualSense: feedback refresh failed: " + it.javaClass.simpleName) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    private fun safeName(d: android.bluetooth.BluetoothDevice): String =
        try { d.name ?: "?" } catch (_: SecurityException) { "?" }

    /** Executor thread. Tries USB, then the vibrator; leaves route=NONE if nothing works. */
    private fun fallback(why: String)
    {
        route = Route.NONE
        if (!fallbackEnabled)
        {
            log("DualSense: route=NONE (" + why + "; fallback is off in Settings), effects are ignored")
            return
        }
        val dev = usbOut.findDevice()
        if (dev == null)
            log("DualSense: no DualSense on USB")
        else if (usbOut.hasPermission(dev))
        {
            if (usbOut.probe(dev)) { useUsb(); return }
            log("DualSense: USB output not accepted by this phone (the kernel driver owns the interface); using the vibrator fallback")
        }
        else
        {
            log("DualSense: DualSense on USB (pid 0x" + Integer.toHexString(dev.productId) + "), asking for USB permission")
            Handler(Looper.getMainLooper()).post {
                if (closed) return@post
                try {
                    usbOut.requestPermission(dev) { granted ->
                        // NIXANI: this runs on the main thread when the user answers the dialog, possibly after the session was closed
                        // and the executor shut down: executor.execute() then threw RejectedExecutionException inside a BroadcastReceiver (crash).
                        if (closed) return@requestPermission
                        try {
                            executor.execute {
                                if (closed) return@execute
                                log("DualSense: USB permission " + (if (granted) "granted" else "denied"))
                                if (granted && route != Route.BLUETOOTH && usbOut.probe(dev)) useUsb()
                            }
                        } catch (_: java.util.concurrent.RejectedExecutionException) {}
                    }
                } catch (e: Exception) { log("DualSense: USB permission request failed: " + e.javaClass.simpleName + ": " + e.message) }
            }
        }
        useVibrator()
    }

    private fun useUsb()
    {
        vibrator?.stop()
        vibrator = null
        usbFailures = 0
        route = Route.USB
        rumbleDedupe.reset()
        log("DualSense: route=USB (triggers + rumble by SET_REPORT; HD haptics are not available on this route)")
    }

    private fun useVibrator()
    {
        val v = ControllerVibrator.find(appContext, allowPhoneVibration)
        if (v == null)
        {
            route = Route.NONE
            log("DualSense: route=NONE (no controller motors found and phone vibration is off), effects are ignored")
            return
        }
        vibrator = v
        route = Route.VIBRATOR
        rumbleDedupe.reset()
        log("DualSense: route=VIBRATOR via " + v.description + "; rumble/haptics as vibration, adaptive triggers can't be sent on this route")
    }

    /** Any thread; never blocks. */
    fun onTriggerEffects(effects: TriggerEffects)
    {
        lastTriggers.set(effects)
        pending.updateAndGet { Pending(effects, it?.rumble, it?.rumbleLight, it?.classicEvent) }
        submit()
    }

    /** heavy (left) and light (right) motor strength 0..255, before the intensity shaping. */
    fun onEmulatedHapticRumble(heavy: Int, light: Int) {
        emulatedHapticEvents.incrementAndGet()
        onRumble(heavy, light)
    }

    fun onRumble(heavy: Int, light: Int = heavy)
    {
        if(hapticsIsolated() || classicOwnsOutput || (route == Route.BLUETOOTH && hdStreamer != null)) {
            emulatedSuppressed.incrementAndGet()
            return
        }
        // Preserve the order of changed 10 ms motor states, especially nonzero
        // immediately followed by zero. The classic path retains its existing priority.
        rumbleCandidates.incrementAndGet()
        emulatedMotors.offer(heavy, light)
        submit()
    }

    private fun enqueueRumble(heavy: Int, light: Int, event: Int?) {
        // Stop must survive a following nonzero callback before the executor wakes.
        val replaced = if(heavy == 0 && light == 0 && event != null) {
            val old = pending.getAndUpdate { it?.triggers?.let { t -> Pending(t, null, null) } }
            urgentStop.getAndSet(Pending(null, 0, 0, event))?.let { traceClassic(it.classicEvent, "duplicate queued stop") }
            old
        } else pending.getAndUpdate { Pending(it?.triggers, heavy, light, event) }
        rumbleCandidates.incrementAndGet()
        if(replaced?.rumble != null) {
            rumbleCoalesced.incrementAndGet()
            traceClassic(replaced.classicEvent, "coalesced before send")
        }
        submit()
    }

    /** True when PS5 rumble is delivered by this class (controller or its fallback), so the phone should not vibrate too. */
    val handlesRumble: Boolean get() = route != Route.NONE
    /** Actual output transport, only used as a fallback when the input monitor cannot resolve it. */
    val activeTransport: String? get() = if(closed) null else when(route) {
        Route.BLUETOOTH -> if(sender.available && !btGoneLogged) "Bluetooth" else null
        Route.USB -> "USB"
        else -> null
    }

    private fun traceClassic(event: Int?, message: String) {
        if(event != null && event <= 50) try {
            executor.execute { log("DualSense: classic rumble #$event $message") }
        } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    /** Firmware-compatible rumble even when HD was negotiated. No synthesized waveform. */
    fun onClassicRumble(left: Int, right: Int)
    {
        val event = ++classicRumbleEvents
        traceClassic(event, "received L=$left R=$right mode=${intensity.label()}")
        if(hapticsIsolated() && (left != 0 || right != 0)) {
            traceClassic(event, "suppressed by mute/input recovery")
            return
        }
        if(route == Route.BLUETOOTH && hdStreamer != null) {
            // A continuous classic rumble can switch the actuator from PCM to motor
            // mode between reports. Keep HD exclusive; non-HD routes retain classic.
            deferredClassic.set(null); lastClassic.set(null); classicOwnsOutput = false
            traceClassic(event, "suppressed: exclusive HD Bluetooth PCM")
            return
        }
        classicOwnsOutput = true
        lastClassic.set(if(left == 0 && right == 0) null else Pending(null, left, right, event))
        emulatedQueueCleared.addAndGet(emulatedMotors.clear().toLong())
        if (route == Route.BLUETOOTH && hdStreamer != null) {
            // Keep the latest genuine classic state separately. PCM takes precedence;
            // a zero arriving before the PCM ends cancels the deferred motor effect.
            deferredClassic.set(Pending(null, left, right, event))
            if(hdStreamer?.hasRecentPcm() == true) classicDeferredCount.incrementAndGet()
            submit()
        } else enqueueRumble(left, right, event)
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun vibrationV2(device: android.bluetooth.BluetoothDevice): Boolean {
        val address = device.address
        val edge = DualSenseEdge.isEdge(0, 0, safeName(device))
        val version = CompatibleVibration.version(address)
        val v2 = CompatibleVibration.supportsV2(edge, version)
        if(lastVibrationDevice != address || lastVibrationV2 != v2) {
            rumbleDedupe.reset()
            lastVibrationDevice = address; lastVibrationV2 = v2
            log("DualSense: compatible vibration ${if(v2) "V2" else "V1"}; controller=${safeName(device)}, firmware feature version=${version?.let { "0x" + it.toString(16) } ?: "unavailable"}; ${if(edge) "Edge supports V2" else if(version == null) "conservative V1 fallback" else "firmware-selected"}")
        }
        return v2
    }

    @Volatile private var hapticsIsolatedUntil = 0L
    @Volatile private var menuHapticsMuted = false

    /** Mute presentation only; never change console negotiation, triggers, or lightbar state. */
    fun setHapticsMuted(muted: Boolean) {
        if(menuHapticsMuted == muted) return
        menuHapticsMuted = muted
        hdStreamer?.setMenuMuted(muted)
        if(muted) {
            emulatedQueueCleared.addAndGet(emulatedMotors.clear().toLong()); deferredClassic.set(null); lastClassic.set(null)
            pending.updateAndGet { it?.triggers?.let { t -> Pending(t, null, null) } }
            urgentStop.set(Pending(null, 0, 0))
            submit()
        }
        log("DualSense: live haptics output " + if(muted) "muted" else "enabled")
    }
    fun isolateHapticsForInputRecovery() {
        hapticsIsolatedUntil = android.os.SystemClock.elapsedRealtime() + 2500L
        emulatedQueueCleared.addAndGet(emulatedMotors.clear().toLong()); deferredClassic.set(null); lastClassic.set(null)
        pending.updateAndGet { it?.triggers?.let { t -> Pending(t, null, null) } }
        urgentStop.set(Pending(null, 0, 0))
        submit()
        hdStreamer?.discardBufferedFrames()
    }
    private fun hapticsIsolated() = menuHapticsMuted || android.os.SystemClock.elapsedRealtime() < hapticsIsolatedUntil

    /** Raw PS5 haptics (stereo int16, 3 kHz); only arrives in HD haptics mode. */
    fun onHapticFrame(pcm: ByteArray, receivedNs: Long = System.nanoTime())
    {
        hapticFrames++
        if(pcm.isEmpty() || pcm.size % 4 != 0) { hapticMalformed++; return }
        hapticSamples += pcm.size / 4
        val streamer = hdStreamer
        if (route == Route.BLUETOOTH && streamer != null)
        {
            hapticToStreamer++
            if (!firstFrameLogged) { firstFrameLogged = true; log("DualSense: first PS5 haptics frame (" + pcm.size + " bytes) -> HD haptics over Bluetooth") }
            streamer.onFrame(pcm, receivedNs)
            return
        }
        if(hapticsIsolated() || (hdHaptics && route == Route.BLUETOOTH)) { hapticSuppressed++; return }
        // Not on Bluetooth: turn the frame into a rumble strength like the native code does (mean |sample| * 2, 3 frames).
        hapticFallback++
        var sum = 0L
        var n = 0
        var i = 0
        while (i + 1 < pcm.size)
        {
            val s = ((pcm[i].toInt() and 0xff) or (pcm[i + 1].toInt() shl 8)).toShort().toInt()
            sum += Math.abs(s) * 2L
            n++
            i += 2
        }
        val strength = if (n == 0) 0 else (sum / n).let { if (it > 100) it else 0 }.coerceAtMost(65535)
        val avg = strength.toInt()
        if (!firstFrameLogged) { firstFrameLogged = true; log("DualSense: PS5 HD haptics frames converted to rumble strength (route " + route + ")") }
        onRumble(avg shr 8)
    }

    private fun shapedRumble(raw: Int?, classic: Boolean): Int? = raw?.let {
        val out = if(classic) intensity.shape(it) else (intensity.shape(it) * vibrationFactor()).toInt()
        if (it > rumblePeakIn) rumblePeakIn = it
        if (out > rumblePeakOut) rumblePeakOut = out
        out
    }

    private fun logRumbleStats()
    {
        val now = System.currentTimeMillis()
        if (rumbleStatsAt == 0L) { rumbleStatsAt = now; return }
        if (now - rumbleStatsAt < 5000 || rumblePeakIn == 0) return
        log("DualSense: rumble [5 s] peak in=" + rumblePeakIn + "/255 -> out=" + rumblePeakOut + "/255 (intensity " + intensity.label() + ", updates=" + rumbleUpdates + ")")
        rumblePeakIn = 0; rumblePeakOut = 0; rumbleStatsAt = now
    }

    /** Send only the microphone indicator using the existing Bluetooth output queue. */
    fun setMuteLed(muted: Boolean) {
        lastMuteLed = muted
        fun attempt(remaining: Int) {
            if(closed || lastMuteLed != muted || route != Route.BLUETOOTH) return
            val device = sender.connectedController()
            if(device != null && sendAux(device) { seq -> OutputReportBuilder.muteLedBluetooth(muted, seq) }) return
            if(remaining > 0 && !closed) runCatching { muteLedExecutor.schedule({ attempt(remaining - 1) }, 10, TimeUnit.MILLISECONDS) }
        }
        if(!closed) runCatching { muteLedExecutor.execute { attempt(20) } }
    }

    // Deadline belongs to the single output executor. Never sleep under the HID gate.
    private var nextOutputMs = 0L
    private val rumbleDedupe = BluetoothRumbleDedupe()
    private var rumbleDuplicates = 0
    private var rumbleSent = 0
    private var rumbleFailed = 0
    private var feedbackGateDeferrals = 0
    private val feedbackStartMs = android.os.SystemClock.elapsedRealtime()
    private val rumbleCandidates = java.util.concurrent.atomic.AtomicLong()
    private val rumbleCoalesced = java.util.concurrent.atomic.AtomicLong()
    private var nextMotorMs = 0L
    private fun submit(delayMs: Long = 0L)
    {
        if (closed || !drainScheduled.compareAndSet(false, true)) return
        try {
            executor.schedule({
                // Leave the latest rumble in the single pending slot while HID is busy.
                // Never queue a trail of old motor states or discard the stop report.
                val now = android.os.SystemClock.elapsedRealtime()
                val motorOnly = route == Route.BLUETOOTH && pending.get()?.let { it.triggers == null && it.rumble != null } == true
                val stop = urgentStop.get() != null || pending.get()?.stop == true
                val waitMs = if(stop) 0L else maxOf(nextOutputMs, if(motorOnly) nextMotorMs else 0L) - now
                if (waitMs > 0L) {
                    drainScheduled.set(false)
                    if (!closed && hasPending()) submit(minOf(waitMs, MIN_INTERVAL_MS))
                    return@schedule
                }
                if (urgentStop.get() == null && pending.get() == null &&
                    deferredClassic.get()?.let { !it.stop } == true && hdStreamer?.hasRecentPcm() == true) {
                    drainScheduled.set(false)
                    if (!closed && hasPending()) submit(20L)
                    return@schedule
                }
                val gated = route == Route.BLUETOOTH && effectsEnabled
                val acquired = !gated || if(!stop && pending.get()?.triggers != null) HidTransportGate.tryFeedbackOutput() else HidTransportGate.tryOutput()
                if(!acquired) feedbackGateDeferrals++
                try { if (!closed && acquired) drain() }
                finally {
                    if (gated && acquired) HidTransportGate.end()
                    if (acquired) nextOutputMs = now + MIN_INTERVAL_MS
                    drainScheduled.set(false)
                    if (!closed && hasPending()) submit(if(urgentStop.get() != null || pending.get()?.stop == true) 2L else if (acquired) (if (emulatedMotors.hasPending()) 0L else MIN_INTERVAL_MS) else if (pending.get()?.triggers != null) 2L else 4L)
                }
            }, delayMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) { drainScheduled.set(false) }
    }

    // ---- NIXANI lightbar ----
    /** Colour (0xRRGGBB) that must be on the controller, or null when nothing was written yet. Added to every trigger/rumble report too. */
    @Volatile private var lightbar: Int? = null
    private val lightbarDirty = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lightbarQueued = java.util.concurrent.atomic.AtomicBoolean(false)
    private var lightbarSent: Int? = null
    private var lightbarLoggedAt = 0L
    private var lightbarRouteLogged = ""
    private var lightbarLastProbe = 0L

    /** Sets the colour to write and sends it (merged into the output report state, so trigger and rumble reports keep it). */
    fun setLightbar(rgb: Int?)
    {
        if (rgb == null || closed) return
        lightbar = rgb and 0xFFFFFF
        lightbarDirty.set(true)
        submitLightbar()
    }

    private fun sendAux(device: android.bluetooth.BluetoothDevice, build: (Int) -> ByteArray): Boolean {
        if(!HidTransportGate.tryFeedbackOutput()) return false
        return try { sender.send(device, build(sender.nextSequence())) }
        finally { HidTransportGate.end() }
    }

    private fun submitLightbar()
    {
        if (closed || lightbarRetryPending.get() || !lightbarQueued.compareAndSet(false, true)) return
        try {
            executor.execute {
                try { drainLightbar() }
                finally {
                    lightbarQueued.set(false)
                    if (lightbarDirty.get() && !lightbarRetryPending.get()) submitLightbar()
                }
            }
        } catch (_: Exception) { lightbarQueued.set(false) }
    }

    /** Executor thread. Sends the lightbar-only report on the current route; retries the route detection at most every 3 s. */
    private fun drainLightbar()
    {
        if (!lightbarDirty.getAndSet(false)) return
        val rgb = lightbar ?: return
        if (route == Route.NONE || route == Route.VIBRATOR)
        {
            val now = System.currentTimeMillis()
            if (now - lightbarLastProbe > 3000)
            {
                lightbarLastProbe = now
                // a controller may have connected since the session started
                if (route != Route.BLUETOOTH && fallbackEnabled)
                {
                    val dev = usbOut.findDevice()
                    if (dev != null && usbOut.hasPermission(dev) && usbOut.probe(dev)) { route = Route.USB; log("Lightbar: USB controller found") }
                }
            }
        }
        val ok: Boolean
        val via: String
        when (route)
        {
            Route.BLUETOOTH ->
            {
                val device = sender.connectedController()
                if (device == null) { btGoneLogged = true; lightbarDirty.set(true); retryLightbar(); return }
                ok = sendAux(device) { seq -> OutputReportBuilder.lightbarBluetooth(rgb, seq) }
                via = "Bluetooth 0x31"
            }
            Route.USB -> { ok = usbOut.send(OutputReportBuilder.lightbarUsb(rgb)); via = "USB 0x02" }
            else ->
            {
                val key = "none" + route
                if (lightbarRouteLogged != key) { lightbarRouteLogged = key; log("Lightbar: no controller output route (" + route + "), colour " + LightbarLogic.hex(rgb) + " not written; will retry") }
                lightbarDirty.set(true)
                retryLightbar()
                return
            }
        }
        if (ok)
        {
            if (lightbarSent != rgb) {
                val now = android.os.SystemClock.elapsedRealtime()
                if(lightbarSent == null || now - lightbarLoggedAt >= 5000L) {
                    lightbarLoggedAt = now
                    log("Lightbar: wrote " + LightbarLogic.hex(rgb) + " via " + via)
                }
                lightbarSent = rgb
            }
        }
        else
        {
            log("Lightbar: write of " + LightbarLogic.hex(rgb) + " via " + via + " failed; will retry")
            lightbarDirty.set(true)
            retryLightbar()
        }
    }

    private fun retryLightbar()
    {
        if (closed || !lightbarRetryPending.compareAndSet(false, true)) return
        try {
            executor.schedule({ lightbarRetryPending.set(false); if (!closed) drainLightbar() }, 1500, TimeUnit.MILLISECONDS)
        } catch (_: Exception) { lightbarRetryPending.set(false) }
    }

    private fun drain()
    {
        if (!effectsEnabled) { pending.set(null); urgentStop.set(null); deferredClassic.set(null); emulatedQueueCleared.addAndGet(emulatedMotors.clear().toLong()); drainLightbar(); return }
        var raw: Pending
        val stop = urgentStop.getAndSet(null)
        if(stop != null) raw = stop else while(true) {
            val current = pending.get()
            if(current == null) {
                val classic = deferredClassic.get()
                if(classic != null && hdStreamer?.hasRecentPcm() != true &&
                    (classic.stop || android.os.SystemClock.elapsedRealtime() >= nextMotorMs)) {
                    if(!deferredClassic.compareAndSet(classic, null)) continue
                    raw = classic
                    break
                }
                // A deferred classic stop during PCM must not switch audio off.
                if(classic?.stop == true && hdStreamer?.hasRecentPcm() == true) {
                    if(deferredClassic.compareAndSet(classic, null)) {
                        traceClassic(classic.classicEvent, "stop during PCM; no motor mode change")
                        finishClassicStop()
                    }
                }
                if(classicOwnsOutput) return
                val emulated = emulatedMotors.poll() ?: return
                raw = Pending(null, emulated.heavy, emulated.light)
                break
            }
            val delayMotor = !current.stop && BluetoothMotorCadence.deferMotor(route == Route.BLUETOOTH, current.rumble != null,
                android.os.SystemClock.elapsedRealtime(), nextMotorMs)
            if(delayMotor && current.triggers == null) return
            val remainder = if(delayMotor) Pending(null, current.rumble, current.rumbleLight, current.classicEvent) else null
            if(pending.compareAndSet(current, remainder)) {
                raw = if(delayMotor) Pending(current.triggers, null, null) else current
                break
            }
        }
        // NIXANI: intensity curve applied once here, so Bluetooth, USB and the vibrator all get the same shaped strength.
        val isolated = hapticsIsolated()
        val classic = raw.classicEvent != null
        var change = Pending(raw.triggers?.let { tuneTriggers(it) },
            if (menuHapticsMuted) raw.rumble?.let { 0 } else if (isolated && !raw.stop) null else shapedRumble(raw.rumble, classic),
            if (menuHapticsMuted) raw.rumbleLight?.let { 0 } else if (isolated && !raw.stop) null else shapedRumble(raw.rumbleLight, classic), raw.classicEvent)
        if (change.triggers == null && change.rumble == null && change.rumbleLight == null) { traceClassic(raw.classicEvent, "suppressed"); return }
        logRumbleStats()
        if (change.triggers != null) triggerEvents++
        val motor = change.rumble
        if (motor != null)
        {
            rumbleUpdates++
            if (!firstRumbleLogged && motor > 0) { firstRumbleLogged = true; log("DualSense: first rumble from PS5 haptics, strength " + motor + "/255, route " + route) }
        }
        when (route)
        {
            Route.BLUETOOTH ->
            {
                val device = sender.connectedController()
                if (device == null)
                {
                    traceClassic(change.classicEvent, "not sent: Bluetooth device absent")
                    if(change.stop) finishClassicStop()
                    if (!btGoneLogged) { btGoneLogged = true; log("DualSense: Bluetooth controller not connected any more") }
                    if (!sender.available) { hdStreamer?.close(); hdStreamer = null; fallback("Bluetooth output stopped") }
                    return
                }
                val now = android.os.SystemClock.elapsedRealtime()
                val v2 = vibrationV2(device)
                if((hdStreamer == null || (hdStreamer?.motorMode == true && !change.stop)) && rumbleDedupe.duplicate(change.rumble, change.rumbleLight, now)) {
                    rumbleDuplicates++
                    traceClassic(change.classicEvent, "unchanged; no motor report (L=${change.rumble} R=${change.rumbleLight})")
                    if(change.stop) finishClassicStop()
                    if(change.triggers == null) return
                    change = Pending(change.triggers, null, null)
                }
                if (hdStreamer != null && change.rumble != null && (!classic || hdStreamer?.hasRecentPcm() == true)) {
                    if(classic && !change.stop) {
                        val deferred = change
                        deferredClassic.updateAndGet { newer ->
                            if(newer != null && (newer.classicEvent ?: 0) > (deferred.classicEvent ?: 0)) newer else deferred
                        }
                        classicDeferredCount.incrementAndGet()
                    } else if(change.stop) finishClassicStop()
                    if(change.triggers == null) return
                    change = Pending(change.triggers, null, null)
                }
                val lb = lightbar
                var report = OutputReportBuilder.outputBluetooth(change.triggers?.left, change.triggers?.right, change.rumble, sender.nextSequence(), change.rumbleLight, vibrationV2 = v2, releaseToAudio = hdHaptics && change.stop)
                if (lb != null) report = OutputReportBuilder.withLightbarBluetooth(report, lb) // NIXANI lightbar: keep the colour in the same output state
                val ok = sender.send(device, report)
                if(change.rumble != null) {
                    if (classic) nextMotorMs = BluetoothMotorCadence.nextDeadline(android.os.SystemClock.elapsedRealtime())
                    if (ok) hdStreamer?.setClassicRumbleActive(!change.stop) // zero motor flags would otherwise keep PCM muted
                    if(ok) rumbleSent++ else rumbleFailed++
                    traceClassic(change.classicEvent, "motor report ${if(ok) "sent" else "failed"} L=${change.rumble} R=${change.rumbleLight} compatible V${if(v2) 2 else 1}")
                    if(ok && change.stop) finishClassicStop()
                    if(!ok && change.stop && sender.available) urgentStop.compareAndSet(null, change)
                }
                if(ok) rumbleDedupe.record(change.rumble, change.rumbleLight, now) else if(change.rumble != null) rumbleDedupe.reset()
                countTrigger(change, ok)
                if (!ok && !sender.available)
                {
                    log("DualSense: Bluetooth send failed, switching to the fallback")
                    hdStreamer?.close()
                    hdStreamer = null
                    fallback("Bluetooth send failed")
                }
            }
            Route.USB ->
            {
                if(rumbleDedupe.duplicate(change.rumble, change.rumbleLight, android.os.SystemClock.elapsedRealtime())) {
                    traceClassic(change.classicEvent, "unchanged; no USB motor report")
                    if(change.stop) finishClassicStop()
                    if(change.triggers == null) return
                    change = Pending(change.triggers, null, null)
                }
                val ok = usbOut.send(DualSenseFeedbackReports.usbWithLightbar(change.triggers?.left, change.triggers?.right, change.rumble, change.rumbleLight, lightbar))
                if(change.rumble != null) {
                    traceClassic(change.classicEvent, "USB motor report ${if(ok) "sent" else "failed"} L=${change.rumble} R=${change.rumbleLight}")
                    if(ok) { rumbleDedupe.record(change.rumble, change.rumbleLight, android.os.SystemClock.elapsedRealtime()); if(change.stop) finishClassicStop() }
                }
                countTrigger(change, ok)
                usbFailures = if (ok) 0 else usbFailures + 1
                if (usbFailures >= 5)
                {
                    log("DualSense: 5 USB sends failed in a row (cable unplugged?), switching to the vibrator fallback")
                    usbOut.close()
                    useVibrator()
                }
            }
            Route.VIBRATOR ->
            {
                if (change.rumble != null || change.rumbleLight != null) {
                    if(!rumbleDedupe.duplicate(change.rumble, change.rumbleLight, android.os.SystemClock.elapsedRealtime())) {
                        vibrator?.set(maxOf(change.rumble ?: 0, change.rumbleLight ?: 0))
                        rumbleDedupe.record(change.rumble, change.rumbleLight, android.os.SystemClock.elapsedRealtime())
                        traceClassic(change.classicEvent, "vibrator fallback (combined motor, not dual-motor verification)")
                    } else traceClassic(change.classicEvent, "unchanged vibrator state")
                    if(change.stop) finishClassicStop()
                }
                dropTrigger(change)
            }
            Route.NONE -> { traceClassic(change.classicEvent, "no output route"); if(change.stop) finishClassicStop(); dropTrigger(change) }
        }

    }

    private fun finishClassicStop() {
        if(urgentStop.get() == null && pending.get()?.classicEvent == null && deferredClassic.get() == null) { classicOwnsOutput = false; hdStreamer?.setClassicRumbleActive(false) }
    }

    /** Scales the force of the game's effect by the strength setting and the PS5's trigger intensity; logs the first few. */
    private fun tuneTriggers(raw: TriggerEffects): TriggerEffects
    {
        val settings = triggerSettings()
        val f = TriggerTuning.factor(settings, ps5Trigger)
        val out = TriggerTuning.scale(raw, f)
        if (triggerLogs < MAX_TRIGGER_LOGS)
        {
            triggerLogs++
            log("DualSense: trigger #" + triggerLogs + " L " + TriggerTuning.describe(raw.left) + " -> " + TriggerTuning.describe(out.left) +
                " | R " + TriggerTuning.describe(raw.right) + " -> " + TriggerTuning.describe(out.right) +
                " (x" + "%.2f".format(f) + " = strength " + settings.strengthPercent + "%" + (if (settings.followPs5) " * PS5 " + ps5Trigger.name.lowercase() + " " + ps5Trigger.factor else "") +
                (if (f > 0.999f && f < 1.001f) ", unchanged" else if (!TriggerTuning.isScalable(raw.left.mode) && !TriggerTuning.isScalable(raw.right.mode)) ", mode not scalable" else "") + ")")
        }
        return out
    }

    private fun countTrigger(change: Pending, ok: Boolean)
    {
        val t = change.triggers ?: return
        if (ok) triggerSent++ else triggerFailed++
        if (!firstTriggerLogged)
        {
            firstTriggerLogged = true
            log("DualSense: first trigger effect L=0x%02x R=0x%02x sent via %s ok=%b".format(t.left.mode, t.right.mode, route, ok))
        }
    }

    private fun dropTrigger(change: Pending)
    {
        if (change.triggers == null) return
        triggerDropped++
        if (!droppedLogged) { droppedLogged = true; log("DualSense: trigger effects received but route " + route + " can't send them (dropped)") }
    }

    /** Turns triggers and motors off, logs a summary and releases everything. Blocks at most ~1 s. */
    fun clearAndClose()
    {
        closed = true
        try { androidx.preference.PreferenceManager.getDefaultSharedPreferences(appContext).unregisterOnSharedPreferenceChangeListener(prefsListener) } catch (_: Throwable) {}
        pending.set(null)
        urgentStop.set(null)
        deferredClassic.set(null)
        emulatedQueueCleared.addAndGet(emulatedMotors.clear().toLong())
        try {
            executor.execute {
                hdStreamer?.close()
                hdStreamer = null
                when (route)
                {
                    Route.BLUETOOTH -> if (sender.available) sender.connectedController()?.let {
                        val v2 = vibrationV2(it)
                        sender.send(it, OutputReportBuilder.outputBluetooth(TriggerEffect.CLEAR, TriggerEffect.CLEAR, rumble = if(rumbleDedupe.duplicate(0, 0, android.os.SystemClock.elapsedRealtime())) null else 0, sequence = sender.nextSequence(), vibrationV2 = v2, releaseToAudio = hdHaptics))
                    }
                    Route.USB -> usbOut.send(DualSenseFeedbackReports.usb(TriggerEffect.CLEAR, TriggerEffect.CLEAR, 0))
                    else -> {}
                }
                vibrator?.stop()
                log("DualSense: session summary: route=" + route + ", trigger events=" + triggerEvents + " (sent " + triggerSent + ", failed " + triggerFailed +
                    ", dropped " + triggerDropped + "), rumble updates=" + rumbleUpdates + ", duplicate Bluetooth rumble reports suppressed=" + rumbleDuplicates + ", motor cap=" + MOTOR_INTERVAL_MS + " ms, motor candidates=" + rumbleCandidates.get() + ", latest-state replacements=" + rumbleCoalesced.get() + ", Bluetooth motor reports sent=" + rumbleSent + ", failed=" + rumbleFailed + ", classic rumble events=" + classicRumbleEvents + ", haptics frames=" + hapticFrames + ", HD requested=" + hdHaptics)
                val duration = ((android.os.SystemClock.elapsedRealtime() - feedbackStartMs).coerceAtLeast(1L)) / 1000.0
                log("DualSense: feedback rates (session elapsed seconds=" + duration + "): motor candidates/s=" + rumbleCandidates.get() / duration +
                    ", successful BT motor reports/s=" + rumbleSent / duration + ", classic events/s=" + classicRumbleEvents / duration +
                    ", emulated haptic callback/s=" + emulatedHapticEvents.get() / duration + ", HD PCM frames/s=" + hapticFrames / duration + ", HID gate deferrals=" + feedbackGateDeferrals +
                    "; motor reports are coalesced states, not PCM frames")
                log("DualSense: HD callback totals: frames=$hapticFrames stereo_samples=$hapticSamples streamer_frames=$hapticToStreamer fallback_frames=$hapticFallback suppressed_frames=$hapticSuppressed malformed_frames=$hapticMalformed classic_deferred=$classicDeferredCount")
                log("DualSense: emulated motor FIFO: overflow=${emulatedMotors.overflow} duplicates=${emulatedMotors.duplicates} cleared=$emulatedQueueCleared suppressed=$emulatedSuppressed")
                if (hdHaptics && hapticFrames == 0L) log("DualSense: no PS5 HD PCM frames received; Bluetooth delivery cannot be verified")
                usbOut.close()
                sender.close()
                runCatching { hdSessionTotals.trace.flush(privateTraceLog) }.onFailure { log("DualSense: private PCM trace could not be saved") }
            }
        } catch (_: Exception) {}
        muteLedExecutor.shutdownNow()
        executor.shutdown()
        try { executor.awaitTermination(1, TimeUnit.SECONDS) } catch (_: InterruptedException) {}
    }

    private companion object
    {
        const val TAG = "DualPlay"
        const val MIN_INTERVAL_MS = 8L
        const val MOTOR_INTERVAL_MS = BluetoothMotorCadence.INTERVAL_MS
        const val MAX_TRIGGER_LOGS = 8
    }
}
