// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.input.InputManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.os.SystemClock
import android.view.InputDevice
import java.util.concurrent.atomic.AtomicInteger
import com.hdrdualcontroller.app.lib.ControllerState

/**
 * NIXANI: reads the DualSense Edge's extra buttons (Fn, back paddles) while a stream is running.
 *
 * In gameplay, prefer unsolicited BT reports; a low-rate extras-only request
 * supports OEMs without passive reports and wired controllers. Standard input stays on Android.
 * Only reads. Nothing is sent to the controller. When the reads fail, stop or the controller goes away, the buttons are reported
 * as released so nothing stays pressed on the console.
 */
class DualSenseEdgeMonitor(
	context: Context,
	private val onButtons: (Int) -> Unit,
	private val log: (String) -> Unit,
	/** Also read a plain DualSense (for its Mute button), not only the Edge. */
	private val includePlainDualSense: () -> Boolean = { false },
	/**
	 * NIXANI v34: while [wantState] is true (picture-in-picture: the stream window is not focused, so Android sends the controller to another
	 * app) every changed report is also delivered as a full controller state; null once when it stops being wanted or the controller goes away.
	 */
	private val onState: ((ControllerState?) -> Unit)? = null,
	private val wantState: () -> Boolean = { false },
	/**
	 * NIXANI v37: the touchpad (click + touch points) of every usable report, and null when the controller goes away or reads fail.
	 * Delivered on the poller thread. Reading the report is what makes the touchpad work even when Android treats it as a mouse.
	 */
	private val onTouchpad: ((DualSenseEdge.TouchpadState?) -> Unit)? = null,
	private val onStatus: ((DualSenseCardMonitor.State) -> Unit)? = null,
	private val interactivePolling: () -> Boolean = { true },
	private val recoveringInput: () -> Boolean = { true },
	private val pollingAllowed: () -> Boolean = { true },
    private val onTimedState: ((ControllerState?, Long, Int) -> Unit)? = null,
    private val gameplaySession: Boolean = false)
{
	private val appContext = context.applicationContext
	@Volatile private var running = false
	// NIXANI: one id per start(). A single shared flag let the old poller carry on (running was true again) when onPause/onResume
	// called stop() and start() quickly, so pollers piled up, each with its own Bluetooth profile proxy and receiver.
	@Volatile private var runId = 0
	@Volatile private var thread: Thread? = null
	private val refreshGeneration = AtomicInteger()

	/** Invalidate a report acquired before the new foreground ownership epoch. */
	fun requestStateRefresh() {
        refreshGeneration.incrementAndGet()
        // Wake a sleeping poller without cancelling an in-flight HID request.
        java.util.concurrent.locks.LockSupport.unpark(thread)
    }

	@Synchronized fun start()
	{
		if(running)
			return
		running = true
		val id = ++runId
		if(gameplaySession) HidTransportGate.streamStarted()
		thread = Thread({
            try { loop(id) }
			catch(e: Throwable) { try { log("DualSense Edge: input poller stopped: " + e.javaClass.simpleName + ": " + e.message) } catch(_: Throwable) {} }
			finally {
                if(gameplaySession) HidTransportGate.streamStopped()
                synchronized(this) { if(current(id)) { running = false; thread = null } }
            }
		}, "DualSenseEdgeInput").also { it.isDaemon = true; it.start() }
	}

	@Synchronized fun stop()
	{
		running = false
		runId++
		thread?.interrupt()
		thread = null
		liveHidResponseTiming.reset()
		onButtons(0)
		onState?.invoke(null)
        onTimedState?.invoke(null, 0L, -1)
		onTouchpad?.invoke(null)
	}

	private fun current(id: Int) = running && runId == id

	private fun loop(id: Int)
	{
		var reader: DualSenseBluetoothInputReader? = DualSenseBluetoothInputReader(appContext) { log(it) }.also { it.start() }
		var priorityRequested = false
		var cachedBt: android.bluetooth.BluetoothDevice? = null
		var btCheckedAt = 0L
		var usbConnection: UsbDeviceConnection? = null
		var usbInterface = -1
		var lastBits = 0
		var failures = 0
		var loggedFirstReport = false
		var loggedNoRead = false
		var rawLogs = 0
		val latencies = ArrayList<Long>()
		var latencyLogged = false
		var detected: String? = null
		var detectedId = -1
        var lastBatteryDescriptor: String? = null
		var lastStatus: DualSenseCardMonitor.State? = null
		var lastStatusAt = 0L
        var lastInvalidStatusLog = -5000L
		fun publishStatus(value: DualSenseCardMonitor.State) {
			if(current(id) && value != lastStatus) {
				lastStatus = value
				onStatus?.invoke(value)
			}
		}
		var deliveredGeneration = -1
		var lastStateKey: List<Any>? = null
		var stateEmitted = false
		var lastStateAt = 0L
		var timingTransport = ""
		var timingLogAt = 0L
		var lastTouchKey: List<Any>? = null
        var lastLiveReportAt = 0L
        val extras = ExtrasFallbackPolicy()
        fun extrasSource(value: String) {
            if(gameplaySession && extras.sourceChanged(value)) log("extras: $value")
        }
		fun clearState() { if(stateEmitted) { stateEmitted = false; lastStateKey = null; onState?.invoke(null); onTimedState?.invoke(null, 0L, -1) } }
		var touchEmitted = false
		fun clearTouch() { lastTouchKey = null; if(touchEmitted) { touchEmitted = false; onTouchpad?.invoke(null) } }
		try
		{
			while(current(id))
			{
				if(!pollingAllowed()) {
                    extras.reset()
					if(lastBits != 0) { lastBits = 0; onButtons(0) }
					clearState(); clearTouch()
					sleep(100)
					continue
				}
				val device = findEdge()
				if(device == null)
				{
                    extras.reset()
					liveHidResponseTiming.reset()
					lastBatteryDescriptor?.let { ControllerBatterySnapshot.invalidate(it) }; lastBatteryDescriptor = null
                    publishStatus(DualSenseCardMonitor.State())
					lastStatusAt = 0L
					if(detected != null)
					{
						log("DualSense Edge: disconnected")
						detected = null
						detectedId = -1
						loggedFirstReport = false
						reader?.close(); reader = null; cachedBt = null; btCheckedAt = 0L
						usbConnection?.close(); usbConnection = null
						failures = 0
					}
					if(lastBits != 0) { lastBits = 0; onButtons(0) }
					clearState()
					clearTouch()
					sleep(500)
					continue
				}
				if(detectedId != device.id)
				{
                    extras.reset()
					liveHidResponseTiming.reset()
					timingTransport = ""
                    latencies.clear(); latencyLogged = false
					if(detectedId != -1) {
						if(lastBits != 0) { lastBits = 0; onButtons(0) }
						clearState(); clearTouch()
						reader?.close(); reader = null; cachedBt = null; btCheckedAt = 0L
						usbConnection?.close(); usbConnection = null
					}
					failures = 0
					loggedFirstReport = false
					lastStatusAt = 0L
					detectedId = device.id
					detected = device.name
					log((if(DualSenseEdge.isEdge(device.vendorId, device.productId, device.name)) "DualSense Edge" else "DualSense") + ": detected '" + device.name + "' (vid 0x" + Integer.toHexString(device.vendorId) + ", pid 0x" + Integer.toHexString(device.productId) + ", input device " + device.id + ")")
				}

				var report: ByteArray? = null
				var transport = "none"
				val started = SystemClock.elapsedRealtime()
                val requestStartedUptime = SystemClock.uptimeMillis()
                var passiveReport = false
                var extrasOnlyReport = false
				val requestGeneration = refreshGeneration.get()
				// Bluetooth first (the controller then also shows up as a Bluetooth HID device), USB otherwise.
				if(reader == null)
					reader = DualSenseBluetoothInputReader(appContext) { log(it) }
				if(!reader.ready)
					reader.start()
				// Avoid a connectedDevices/name Binder round trip on every report.
                // Revalidate within 500 ms and immediately on transport failure.
                if(reader.ready && (btCheckedAt == 0L || started - btCheckedAt >= (if(cachedBt == null) 100L else 500L))) {
                    cachedBt = reader.connectedController("Edge")
                    btCheckedAt = started
                }
                val bt = if(reader.ready) cachedBt else null
				if(bt != null)
				{
					transport = "Bluetooth"
					if(!priorityRequested)
					{
						priorityRequested = true
						log(BluetoothLinkPriority.requestHigh(bt))
					}
                    extras.selectTransport(transport, started)
                    report = reader.takePassiveReport(bt)
                    passiveReport = report != null
                    if(passiveReport) {
                        extras.notePassive(started)
                        extrasSource("unsolicited")
                    } else if(gameplaySession && extras.requestDue(started)) {
                        extrasOnlyReport = true
                        report = reader.requestInputReport(bt, DualSenseEdge.REPORT_BT,
                            ExtrasFallbackPolicy.REQUEST_TIMEOUT_MS, extrasOnly = true)
                        extrasSource("fallback request ${ExtrasFallbackPolicy.REQUEST_INTERVAL_MS} ms")
                    } else if(!gameplaySession) {
                        report = reader.requestInputReport(bt, DualSenseEdge.REPORT_BT, 250L)
                        if(report == null && reader.lastRequestDeferred) { sleep(8); continue }
                    }
				}
				else
				{
					val usb = findUsbEdge()
					if(usb != null)
					{
						val manager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
						if(!manager.hasPermission(usb))
						{
							if(!loggedNoRead)
							{
								loggedNoRead = true
								log("DualSense Edge: USB permission not granted yet; extra buttons can't be read over USB until it is (connect over Bluetooth, or allow USB access when asked)")
							}
						}
						else
						{
							if(usbConnection == null)
							{
								usbConnection = manager.openDevice(usb)
								usbInterface = (0 until usb.interfaceCount).map { usb.getInterface(it) }.firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_HID }?.id ?: 3
							}
							transport = "USB"
							extras.selectTransport(transport, started)
                            if(gameplaySession && extras.requestDue(started) && HidTransportGate.beginExtrasRequest()) {
                                extrasOnlyReport = true
                                try { report = usbConnection?.let { readUsb(it, usbInterface) } }
                                finally { HidTransportGate.finishReportRequest() }
                                extrasSource("USB")
                            } else if(!gameplaySession && !HidTransportGate.gameplayActive) {
                                report = usbConnection?.let { readUsb(it, usbInterface) }
                            }
						}
					}
					else if(!reader.ready)
					{
						if(!loggedNoRead)
						{
							loggedNoRead = true
							log("DualSense Edge: Bluetooth HID Host is still connecting; extra buttons will be read when the proxy is ready")
						}
					}
					else if(!loggedNoRead)
					{
						loggedNoRead = true
						log("DualSense Edge: no Bluetooth HID device and no USB device to read the extra buttons from")
					}
				}
				if(transport == "none") extras.reset()
                val took = SystemClock.elapsedRealtime() - started
				if(!current(id)) break // a stopped poll may return after the replacement monitor starts
				if(requestGeneration != refreshGeneration.get() || !pollingAllowed()) continue // old focus epoch or isolation
				val forceSnapshot = deliveredGeneration != requestGeneration

                // Publish controller-reported charging and level from the same shared source.
                if(lastBatteryDescriptor != device.descriptor) {
                    lastBatteryDescriptor?.let { ControllerBatterySnapshot.invalidate(it) }
                    lastBatteryDescriptor = device.descriptor
                }
                val expectedId = if(transport == "USB") DualSenseStatusParser.REPORT_USB else DualSenseStatusParser.REPORT_BT
                val previousStatus = ControllerBatterySnapshot.current(device.descriptor, transport)
                val rawStatus = if(passiveReport || transport == "USB" || extrasOnlyReport)
                    DualSenseStatusParser.parse(report, expectedId) else null
                // Requested gameplay reports contribute headset state, not battery;
                // keep Android primary and preserve any last valid passive battery.
                val parsedStatus = if(extrasOnlyReport) ExtrasFallbackPolicy.headsetOnly(rawStatus, previousStatus)
                    else rawStatus
                if(parsedStatus != null) {
                    ControllerBatterySnapshot.record(device.descriptor, transport, parsedStatus)
                    if(previousStatus != parsedStatus) log("DualSense status controller=" + device.name + " transport=" + transport +
                        " status0/1/2=" + listOf(parsedStatus.rawStatus0, parsedStatus.rawStatus1, parsedStatus.rawStatus2).joinToString("/") { it.toString(16) } +
                        " battery=" + parsedStatus.batteryPercent + " charge=" + parsedStatus.charge + " headphones=" + parsedStatus.headphonesPlugged + " mic=" + parsedStatus.micPlugged)
                }
                else if(report != null && started - lastInvalidStatusLog >= 5000L) {
                    lastInvalidStatusLog = started
                    log("DualSense status " + device.name + ": " + DualSenseStatusParser.invalidDetail(report, expectedId))
                }
                if(onStatus != null && (lastStatusAt == 0L || (parsedStatus != null && parsedStatus != previousStatus) || started - lastStatusAt >= 500L)) {
                    lastStatusAt = started
                    val isEdge = DualSenseEdge.isEdge(device.vendorId, device.productId, device.name)
                    val status = ControllerBatterySnapshot.current(device.descriptor, transport)
                    val battery = AndroidControllerBattery.from(device)
                    publishStatus(DualSenseCardMonitor.State(true, device.name, battery?.percent ?: status?.batteryPercent,
                        battery?.charging ?: (status?.charging == true), status?.headphonesPlugged,
                        if(battery != null) DualSenseCardMonitor.Source.ANDROID_BATTERY
                        else if(status == null) DualSenseCardMonitor.Source.NONE
                        else if(transport == "USB") DualSenseCardMonitor.Source.USB_REPORT else DualSenseCardMonitor.Source.BT_REPORT,
                        isEdge, transport))
                }

				val bits = ExtrasFallbackPolicy.buttons(report, expectedId)
				if(bits == null)
				{
                    if(gameplaySession && (transport == "Bluetooth" || transport == "USB")) {
                        if(SystemClock.elapsedRealtime() - lastLiveReportAt >= 500L) {
                            if(lastBits != 0) { lastBits = 0; onButtons(0) }
                            clearState(); clearTouch()
                        }
                        sleep(10); continue
                    }
					failures++
                    // A missing broadcast while output is busy is not a broken HID proxy.
                    // Only renew a confirmed unavailable service/device (or failed USB transport).
                    if(failures == 8 || failures % 24 == 0) {
                        if(transport == "Bluetooth" && reader?.ready == true && reader?.connectedController("Edge") != null) {
                            log("DualSense Edge: $failures missed HID responses; controller and proxy still connected, retaining transport")
                        } else {
                            log("DualSense Edge: $failures failed reads ($transport); renewing unavailable HID transport")
                            reader?.close(); reader = null; cachedBt = null; btCheckedAt = 0L
                            usbConnection?.close(); usbConnection = null
                        }
                    }
					if(lastBits != 0) { lastBits = 0; onButtons(0) }
					clearState()
					clearTouch()
					sleep(HidPollCadence.failureDelayMs(failures, recoveringInput()))
					continue
				}
				lastLiveReportAt = SystemClock.elapsedRealtime()
                if(timingTransport != transport) { liveHidResponseTiming.reset(); timingTransport = transport; latencies.clear(); latencyLogged = false }
				if(interactivePolling()) {
					val stamp = SystemClock.elapsedRealtimeNanos()
					liveHidResponseTiming.record(stamp)
					if(started - timingLogAt >= 5000L) {
						timingLogAt = started
						val sample = liveHidResponseTiming.snapshot(stamp)
						log("HID input reports ($transport): samples=" + sample.samples + ", rate=" + sample.rateHz + " Hz, jitter=" + sample.jitterMs + " ms, max gap=" + sample.maxIntervalMs + " ms; hardware polling rate unavailable")
					}
				} else liveHidResponseTiming.reset()
				failures = 0
				loggedNoRead = false
				if(!loggedFirstReport)
				{
					loggedFirstReport = true
					log("DualSense Edge: first read over " + transport + ": " + DualSenseEdge.describe(report!!))
				}
				if(!latencyLogged)
				{
					latencies += took
					if(latencies.size >= 20)
					{
						latencyLogged = true
						log("DualSense Edge: input report read latency over " + transport + ": avg " + String.format(java.util.Locale.US, "%.1f", latencies.average()) + " ms, max " + latencies.max() + " ms (20 successful reads; report wait/parse timing over Bluetooth, not controller-to-app delay)")
					}
				}
				if(extrasOnlyReport) clearTouch()
                if(onState != null || onTimedState != null)
				{
					if(wantState() && !gameplaySession)
					{
						val st = DualSenseEdge.parseState(report, if(transport == "USB") DualSenseEdge.REPORT_USB else DualSenseEdge.REPORT_BT)
						if(st != null)
						{
							val key = listOf<Any>(st.buttons, st.l2State, st.r2State, st.leftX, st.leftY, st.rightX, st.rightY)
							if(forceSnapshot || key != lastStateKey || started - lastStateAt >= 100L)
							{
								if(!current(id) || requestGeneration != refreshGeneration.get()) continue
								lastStateKey = key
								lastStateAt = started
								stateEmitted = true
								onState?.invoke(st)
                                onTimedState?.invoke(st, requestStartedUptime - if(passiveReport) 50L else 0L, device.id)
							}
						}
					}
					else
						clearState()
				}
				if(!current(id) || requestGeneration != refreshGeneration.get()) continue
				if(onTouchpad != null && !extrasOnlyReport)
				{
					val tp = DualSenseEdge.parseTouchpad(report, if(transport == "USB") DualSenseEdge.REPORT_USB else DualSenseEdge.REPORT_BT)
					if(tp != null)
					{
						val touchKey = listOf<Any>(tp.click) + tp.points.flatMap {
							if(it.down) listOf(it.down, it.id, it.x, it.y) else listOf(false)
						}
						if(forceSnapshot || touchKey != lastTouchKey) {
							lastTouchKey = touchKey
							touchEmitted = true
							onTouchpad.invoke(tp)
						}
					}
				}
				if(!current(id) || requestGeneration != refreshGeneration.get()) continue
				if(forceSnapshot || bits != lastBits)
				{
					if(bits != lastBits && rawLogs < RAW_LOG_LIMIT)
					{
						rawLogs++
						log("DualSense Edge: " + DualSenseEdge.describe(report!!))
					}
					lastBits = bits
					onButtons(bits)
				}
				// One outstanding request at a time. Count the request/parse time
				// toward the foreground period instead of adding 15 ms to every report.
				deliveredGeneration = requestGeneration
				val elapsed = SystemClock.elapsedRealtime() - started
				if(requestGeneration == refreshGeneration.get())
					sleep(HidPollCadence.delayMs(elapsed, interactivePolling(), recoveringInput(), transport == "Bluetooth"))
			}
		}
		finally
		{
			// A superseded poller must not neutralize a newer poller's report.
			if(current(id))
			{
				liveHidResponseTiming.reset()
				if(stateEmitted) runCatching { onState?.invoke(null); onTimedState?.invoke(null, 0L, -1) }
				if(touchEmitted) runCatching { onTouchpad?.invoke(null) }
				if(lastBits != 0) onButtons(0)
			}
			runCatching { reader?.close() }
			runCatching { usbConnection?.close() }
		}
	}

	private fun sleep(ms: Long)
	{
		java.util.concurrent.locks.LockSupport.parkNanos(ms.coerceAtLeast(1L) * 1_000_000L)
	}

	@SuppressLint("MissingPermission")
	private fun readUsb(connection: UsbDeviceConnection, iface: Int): ByteArray?
	{
		val buf = ByteArray(64)
		// HID class request GET_REPORT (0x01), report type Input (1) in the high byte, report id 1; device-to-host class/interface.
		val n = connection.controlTransfer(0xA1, 0x01, (1 shl 8) or DualSenseEdge.REPORT_USB, iface, buf, buf.size, 100)
		return if(n > 0) buf.copyOf(n) else null
	}

	private fun findUsbEdge(): UsbDevice? =
		(appContext.getSystemService(Context.USB_SERVICE) as? UsbManager)?.deviceList?.values?.firstOrNull {
			it.vendorId == DualSenseEdge.VENDOR_SONY && (it.productId == DualSenseEdge.PRODUCT_EDGE || (includePlainDualSense() && it.productId == DualSenseEdge.PRODUCT_DUALSENSE))
		}

	private fun findEdge(): InputDevice? = findEdgeDevice() ?: if(includePlainDualSense()) findDualSenseDevice() else null

	companion object
	{
		const val POLL_MS = 15L
		const val RAW_LOG_LIMIT = 12

		/** Any connected DualSense (Edge or not) as an Android input device, or null. */
		fun findDualSenseDevice(): InputDevice? =
			InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.firstOrNull {
				!it.isVirtual && DualSenseEdge.isDualSense(it.vendorId, it.productId, it.name) && com.hdrdualcontroller.app.input.SystemInput.gameController(it.sources)
			}

		/** The connected DualSense Edge as an Android input device, or null. */
		fun findEdgeDevice(): InputDevice? =
			InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.firstOrNull {
				!it.isVirtual && DualSenseEdge.isEdge(it.vendorId, it.productId, it.name) && com.hdrdualcontroller.app.input.SystemInput.gameController(it.sources)
			}
	}
}
