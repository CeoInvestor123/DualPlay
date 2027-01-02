// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import com.hdrdualcontroller.app.common.LogManager
import com.hdrdualcontroller.app.psn.PsnDiag
import java.io.Closeable

/**
 * NIXANI: DualSense card. Watches for a connected DualSense and publishes its battery, charging and headphone jack
 * state to the main screen card.
 *
 * Sources, in order:
 *  1. Bluetooth input report 0x31 read with BluetoothHidHost.getReport ([DualSenseBluetoothInputReader]): battery and
 *     charging from byte 54, headphone jack from byte 55.
 *  2. USB input report 0x01 where permission is available.
 *     No Android battery fallback: it can report fake full charge or an old estimate.
 * The controller list is checked every [PRESENCE_POLL_MS]; the battery/jack report is read every [STATUS_POLL_MS]
 * (one second) and right away when a controller connects or disconnects.
 */
class DualSenseCardMonitor(context: Context, private val listener: (State) -> Unit): Closeable
{
	enum class Source { NONE, BT_REPORT, ANDROID_BATTERY, USB_REPORT }

	data class State(
		val connected: Boolean = false,
		val name: String? = null,
		val batteryPercent: Int? = null,
		val charging: Boolean = false,
		/** null = unknown (no input report available) */
		val headphonesPlugged: Boolean? = null,
		val source: Source = Source.NONE,
		/** NIXANI: the controller is a DualSense Edge (VID 0x054C, PID 0x0DF2); the card then reads "DualSense Edge". */
		val edge: Boolean = false,
		val transport: String = "Unknown",
	)

	private val appContext = context.applicationContext
	private val mainHandler = Handler(android.os.Looper.getMainLooper())
	private var thread: HandlerThread? = null
	private var handler: Handler? = null
	@Volatile private var running = false
	@Volatile private var reader: DualSenseBluetoothInputReader? = null
	@Volatile private var readerStarted = false
	private var lastStatusReadMs = 0L
	private var lastPublished: State? = null
	private var lastKey: String? = null
	private var btReportFailures = 0
    private var lastControllerDescriptor: String? = null

	private val tick = object: Runnable
	{
		override fun run()
		{
			if(!running)
				return
			runCatching { poll(force = false) }.onFailure { log("DualSense card: poll failed: " + it.javaClass.simpleName + ": " + it.message) }
			handler?.postDelayed(this, PRESENCE_POLL_MS)
		}
	}

	private val refreshNow = Runnable {
		if(running)
		{
			lastStatusReadMs = 0L
			runCatching { poll(force = true) }
		}
	}

	private val inputListener = object: InputManager.InputDeviceListener
	{
		override fun onInputDeviceAdded(deviceId: Int) = scheduleRefresh()
		override fun onInputDeviceRemoved(deviceId: Int) = scheduleRefresh()
		override fun onInputDeviceChanged(deviceId: Int) {
            val d = InputDevice.getDevice(deviceId)
            if(d?.vendorId == VENDOR_SONY) scheduleRefresh()
        }
	}

	private val btReceiver = object: BroadcastReceiver()
	{
		override fun onReceive(context: Context?, intent: Intent?) = scheduleRefresh()
	}

	fun start()
	{
		if(running)
			return
		running = true
		val t = HandlerThread("DualSenseCard").also { it.start() }
		thread = t
		handler = Handler(t.looper)
		runCatching { appContext.getSystemService(InputManager::class.java)?.registerInputDeviceListener(inputListener, handler) }
		runCatching {
			val filter = IntentFilter().apply {
				addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
				addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(android.hardware.usb.UsbManager.ACTION_USB_DEVICE_DETACHED)
			}
			if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
				appContext.registerReceiver(btReceiver, filter, null, handler, Context.RECEIVER_EXPORTED)
			else
				appContext.registerReceiver(btReceiver, filter, null, handler)
		}
		handler?.post { log("DualSense card: monitor started"); tick.run() }
	}

	fun stop()
	{
		if(!running)
			return
		running = false
		runCatching { appContext.getSystemService(InputManager::class.java)?.unregisterInputDeviceListener(inputListener) }
		runCatching { appContext.unregisterReceiver(btReceiver) }
		handler?.removeCallbacksAndMessages(null)
		val r = reader
		reader = null
		handler?.post { r?.close() }
		readerStarted = false
		thread?.quitSafely()
		thread = null
		handler = null
	}

	override fun close() = stop()

	private fun scheduleRefresh()
	{
		val h = handler ?: return
		h.removeCallbacks(refreshNow)
		h.postDelayed(refreshNow, 400L)
	}

	private fun findInputDevice(): InputDevice? =
		InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }.firstOrNull { d ->
			d.vendorId == VENDOR_SONY && (d.productId == PRODUCT_DUALSENSE || d.productId == PRODUCT_DUALSENSE_EDGE ||
				d.name.contains("DualSense", true))
		}

	private fun poll(force: Boolean)
	{
		val input = findInputDevice()
		var bt: BluetoothDevice? = null
		if(!running)
			return // stop() ran while this poll was queued: do not open a reader nobody will close
		if(reader == null)
			reader = DualSenseBluetoothInputReader(appContext) { line ->
				handler?.post { if(running) log(line) }
			}
		val rd = reader
		if(rd != null)
		{
			if(!readerStarted)
				readerStarted = rd.start()
			bt = rd.connectedController()
		}
		val connected = input != null || bt != null
		if(!connected)
		{
			lastControllerDescriptor?.let { ControllerBatterySnapshot.invalidate(it) }
            lastControllerDescriptor = null
            publish(State(), "none")
			lastStatusReadMs = 0L
			return
		}

		val now = SystemClock.elapsedRealtime()
		val previous = lastPublished
        val descriptor = input?.descriptor
        if(descriptor != lastControllerDescriptor) {
            lastControllerDescriptor?.let { ControllerBatterySnapshot.invalidate(it) }
            lastControllerDescriptor = descriptor
        }
		// While only the fallback is available (e.g. the HID Host proxy is still connecting), look again every few seconds.
		val interval = if(previous?.source != Source.BT_REPORT || previous?.transport?.startsWith("Unknown") == true) FALLBACK_RETRY_MS else STATUS_POLL_MS
		if(!force && previous != null && previous.connected && lastStatusReadMs != 0L && now - lastStatusReadMs < interval)
			return
		lastStatusReadMs = now

		val name = input?.name ?: safeBtName(bt)
		val edge = (input != null && DualSenseEdge.isEdge(input.vendorId, input.productId, input.name)) || DualSenseEdge.isEdge(0, 0, name)
		val usbDevices = runCatching { appContext.getSystemService(android.hardware.usb.UsbManager::class.java)?.deviceList?.values.orEmpty() }.getOrDefault(emptyList())
        val usbPresent = input != null && usbDevices.any { it.vendorId == input.vendorId && it.productId == input.productId }
        val verifiedBt = bt != null || (input != null && runCatching {
            appContext.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty().any { d ->
                val n = d.name.orEmpty()
                val matches = if(edge) n.contains("DualSense Edge", true) else
                    (n.contains("DualSense", true) && !n.contains("Edge", true)) || n.equals("Wireless Controller", true)
                matches && (runCatching { d.javaClass.getMethod("isConnected").invoke(d) == true }.getOrDefault(false))
            }
        }.getOrDefault(false))
        val transport = when {
            verifiedBt && usbPresent -> "Unknown (multiple connections)"
            verifiedBt -> "Bluetooth"
            usbPresent -> "USB"
            else -> "Unknown"
        }
        val tag = if(edge) " [DualSense Edge]" else ""
		var status: DualSenseStatusParser.Status? = null
		if(bt != null && rd != null && rd.ready && transport != "Unknown (multiple connections)")
		{
			// Probe only from idle status polling. Never request firmware in the gameplay input path.
            if(!edge && CompatibleVibration.shouldProbe(bt.address, now)) {
                val firmware = rd.requestInputReport(bt, reportId = 0x20, timeoutMs = 150L, statusOnly = true, feature = true)
                CompatibleVibration.record(bt.address, firmware)
            }
            val report = rd.takePassiveReport(bt)
			status = DualSenseStatusParser.parse(report, DualSenseStatusParser.REPORT_BT)
            if(status == null && report != null && now - lastInvalidStatusLog >= 5000L) {
                lastInvalidStatusLog = now
                log("DualSense status " + name + ": " + DualSenseStatusParser.invalidDetail(report, DualSenseStatusParser.REPORT_BT))
            }
		}
        if(bt == null && !verifiedBt && usbPresent && !HidTransportGate.gameplayActive) {
            val manager = appContext.getSystemService(android.hardware.usb.UsbManager::class.java)
            val usb = usbDevices.firstOrNull { it.vendorId == input?.vendorId && it.productId == input?.productId }
            if(manager != null && usb != null && manager.hasPermission(usb)) {
                status = runCatching {
                    val connection = manager.openDevice(usb)
                    if(connection != null) try {
                        val iface = (0 until usb.interfaceCount).map { usb.getInterface(it) }
                            .firstOrNull { it.interfaceClass == android.hardware.usb.UsbConstants.USB_CLASS_HID }?.id ?: 3
                        val bytes = ByteArray(64)
                        val n = connection.controlTransfer(0xA1, 0x01, 0x101, iface, bytes, bytes.size, 100)
                        if(n > 0) DualSenseStatusParser.parse(bytes.copyOf(n), DualSenseStatusParser.REPORT_USB) else null
                    } finally { connection.close() } else null
                }.getOrNull()
            }
        }
        val reportTransport = if(bt != null || verifiedBt) "Bluetooth" else if(usbPresent) "USB" else "Unknown"
        if(status != null && descriptor != null) ControllerBatterySnapshot.record(descriptor, reportTransport, status)
        if(status == null && descriptor != null) status = ControllerBatterySnapshot.current(descriptor, reportTransport)
        val battery = AndroidControllerBattery.from(input)
        if(battery != null) {
            publish(State(true, name, battery.percent, battery.charging, status?.headphonesPlugged, Source.ANDROID_BATTERY, edge, transport),
                "connected '" + name + "' source=Android battery level=" + battery.percent + " charging=" + battery.charging + " headset=" + status?.headphonesPlugged)
            return
        }
        if(status != null)
        {
			btReportFailures = 0
			publish(State(true, name, status.batteryPercent, status.charging, status.headphonesPlugged, if(reportTransport == "USB") Source.USB_REPORT else Source.BT_REPORT, edge, transport),
				"connected '" + name + "'" + tag + ", source=HID input report, battery=" + (status.batteryPercent?.toString() ?: "?") +
					"% (" + status.charge + "), headphones=" + (if(status.headphonesPlugged) "plugged" else "unplugged") +
					(if(status.micPlugged) ", mic plugged" else "") + " status0/1/2=" + listOf(status.rawStatus0, status.rawStatus1, status.rawStatus2).joinToString("/") { it.toString(16) })
			return
		}
		if(bt != null)
			btReportFailures++

        // A failed poll is unknown, never Android's cached estimate or synthetic full charge.
        publish(State(true, name, null, false, null, Source.NONE, edge, transport),
            "connected '" + name + "'" + tag + ", battery unavailable (awaiting HID report)")

	}

	private fun safeBtName(d: BluetoothDevice?): String? = try { d?.name } catch(_: Throwable) { null }

	private fun publish(state: State, key: String)
	{
		val previous = lastPublished
		lastPublished = state
		if(key != lastKey)
		{
			lastKey = key
			log(if(state.connected) "DualSense card: " + key else "DualSense card: no DualSense connected")
		}
		if(previous == state)
			return
		mainHandler.post { listener(state) }
	}

	private fun log(text: String)
	{
		val line = if(text.startsWith("DualSense card:")) text else "DualSense card: " + text
		Log.i("DualPlay", line)
		runCatching { PsnDiag.init(appContext); PsnDiag.log(line) }
		// Also into the newest session log, so the lines show up in Settings > Session Logs.
		runCatching { LogManager(appContext).files.firstOrNull()?.file?.appendText("[I] " + line + "\n") }
	}

    private var lastInvalidStatusLog = -5000L
	companion object
	{
		const val PRESENCE_POLL_MS = 1_000L
		const val STATUS_POLL_MS = 1_000L
		const val FALLBACK_RETRY_MS = 1_000L
		const val VENDOR_SONY = 0x054c
		const val PRODUCT_DUALSENSE = 0x0ce6
		const val PRODUCT_DUALSENSE_EDGE = 0x0df2
	}
}
