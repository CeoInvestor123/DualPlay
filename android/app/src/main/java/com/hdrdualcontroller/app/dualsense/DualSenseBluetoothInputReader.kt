// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Method
import java.util.concurrent.Executors
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * NIXANI: DualSense card. Reads input reports from the Bluetooth DualSense through the hidden
 * BluetoothHidHost.getReport(device, type, id, bufferSize) API, the same HID Host profile (4) that
 * [DualSenseBluetoothSender] uses for output reports. The answer arrives as the protected broadcast
 * "android.bluetooth.input.profile.action.REPORT" (ported from the Senshi DualSenseBtHidBridge).
 * Only reads; it never sends anything to the controller. Call from a background thread.
 */
class DualSenseBluetoothInputReader(context: Context, private val log: (String) -> Unit)
{
	private val appContext = context.applicationContext
	private var adapter: android.bluetooth.BluetoothAdapter? = null
	@Volatile private var proxy: BluetoothProfile? = null
	@Volatile private var proxyRequested = false
	@Volatile private var getReportMethod: Method? = null
	@Volatile private var closed = false // NIXANI: the proxy callback can arrive after close()
	private var receiverRegistered = false
	private var receiverThread: HandlerThread? = null
	private val pending = AtomicReference<Pending?>(null)
	private var loggedUnavailable = false
    private data class Passive(val device: BluetoothDevice, val bytes: ByteArray, val atNs: Long)
    private val passive = AtomicReference<Passive?>(null)
    @Volatile var lastRequestTimedOut = false
        private set
    private var lastPassiveNs = 0L
    @Volatile var lastRequestDeferred = false
        private set
    /** Some Android HID hosts broadcast unsolicited input. Prefer fresh events if present. */
    fun takePassiveReport(device: BluetoothDevice): ByteArray? {
        val value = passive.get() ?: return null
        if (value.device != device || value.atNs <= lastPassiveNs ||
            System.nanoTime() - value.atNs > 50_000_000L) return null
        lastPassiveNs = value.atNs
        return value.bytes
    }

	private class Pending(val device: BluetoothDevice, val reportId: Int, val latch: CountDownLatch, val result: AtomicReference<ByteArray?>)

	val ready: Boolean get() = proxy != null

	private val receiver = object: BroadcastReceiver()
	{
		override fun onReceive(context: Context?, intent: Intent?)
		{
			if(intent?.action != ACTION_REPORT)
				return
			val bytes = intent.getByteArrayExtra(EXTRA_REPORT) ?: return
			val idExtra = intent.getIntExtra(EXTRA_REPORT_ID, -1)
			val p = pending.get()
			@Suppress("DEPRECATION")
			val source = if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
				intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
			else intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
			val rawId = bytes.firstOrNull()?.toInt()?.and(0xFF) ?: -1
			// Do not confuse solicited broadcasts (including other readers) with continuous inbound activity.
            if(source != null) {
                val full = if(rawId == DualSenseStatusParser.REPORT_BT && bytes.size == 78) bytes
                    else if(idExtra == DualSenseStatusParser.REPORT_BT && bytes.size == 77) byteArrayOf(0x31) + bytes else null
                if(full != null && p == null && HidTransportGate.passiveReportAllowed() && DualSenseStatusParser.parse(full) != null) {
                    val stamp = System.nanoTime()
                    passive.set(Passive(source, full, stamp))
                    if(HidTransportGate.gameplayActive) BtInputHealth.noteRaw(stamp)
                }
            }
            if (p == null) return
            if(source != null && source != p.device) return
            if(idExtra >= 0 && (idExtra and 0xFF) != p.reportId && rawId != p.reportId)
				return
			if(idExtra < 0 && rawId != p.reportId && bytes.size >= 78)
				return
			val normalized = if(rawId == p.reportId) bytes else byteArrayOf(p.reportId.toByte()) + bytes
			if(pending.get() === p && p.result.compareAndSet(null, normalized)) p.latch.countDown()
		}
	}

	private val serviceListener = object: BluetoothProfile.ServiceListener
	{
		override fun onServiceConnected(profile: Int, p: BluetoothProfile)
		{
			if(profile != PROFILE_HID_HOST)
				return
			if(closed)
			{
				// close() ran before the system answered: nobody owns this proxy any more, give it back (it used to leak)
				profileWorker.execute { runCatching { adapter?.closeProfileProxy(PROFILE_HID_HOST, p) } }
				return
			}
			proxy = p
			getReportMethod = null
			proxyRequested = false
			profileWorker.execute {
				if(!closed && proxy === p) runCatching { resolveGetReport(p) }
					.onFailure { if(!closed && proxy === p) unavailable(it.javaClass.simpleName) }
			}
		}

		override fun onServiceDisconnected(profile: Int)
		{
			if(profile == PROFILE_HID_HOST)
			{
				proxy = null
                proxyRequested = false
				getReportMethod = null
			}
		}
	}

	fun hasPermission(): Boolean =
		appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

	/** Asks for the HID Host proxy (asynchronous). Returns false if it can't be used at all. */
	fun start(): Boolean
	{
		if(closed)
			return false
		if(!hasPermission())
			return unavailable("Bluetooth permission (BLUETOOTH_CONNECT) not granted")
		return try
		{
			HiddenApiBypass.addHiddenApiExemptions("Landroid/bluetooth/")
			if(proxy == null && !proxyRequested)
			{
				val bt = appContext.getSystemService(BluetoothManager::class.java)?.adapter
					?: return unavailable("no Bluetooth adapter")
				adapter = bt
				proxyRequested = true
				if(!bt.getProfileProxy(appContext, serviceListener, PROFILE_HID_HOST))
				{
					proxyRequested = false
					return unavailable("getProfileProxy(HID_HOST) returned false")
				}
			}
			registerReceiver()
			true
		}
		catch(e: Throwable)
		{
			unavailable(e.javaClass.simpleName + ": " + e.message)
		}
	}

	private fun resolveGetReport(p: BluetoothProfile)
	{
		val classes = LinkedHashSet<Class<*>>()
		classes += p.javaClass
		runCatching { Class.forName("android.bluetooth.BluetoothHidHost") }.getOrNull()?.let { classes += it }
		for(c in classes)
		{
			val m = c.methods.firstOrNull { m ->
				m.name == "getReport" && m.parameterTypes.size == 4 &&
					BluetoothDevice::class.java.isAssignableFrom(m.parameterTypes[0])
			} ?: c.declaredMethods.firstOrNull { m ->
				m.name == "getReport" && m.parameterTypes.size == 4 &&
					BluetoothDevice::class.java.isAssignableFrom(m.parameterTypes[0])
			}
			if(m != null)
			{
				m.isAccessible = true
				if(closed || proxy !== p) return
				getReportMethod = m
				log("DualSense card: BluetoothHidHost.getReport available (" + m.parameterTypes.joinToString { it.simpleName } + ")")
				return
			}
		}
		unavailable("BluetoothHidHost.getReport not found")
	}

	private fun registerReceiver()
	{
		if(receiverRegistered || closed)
			return
		val thread = HandlerThread("DualSenseCardReports").also { it.start() }
		receiverThread = thread
		val filter = IntentFilter(ACTION_REPORT)
		if(Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
			appContext.registerReceiver(receiver, filter, Manifest.permission.BLUETOOTH_CONNECT, Handler(thread.looper), Context.RECEIVER_EXPORTED)
		else
			appContext.registerReceiver(receiver, filter, Manifest.permission.BLUETOOTH_CONNECT, Handler(thread.looper))
		receiverRegistered = true
	}

	/** The DualSense connected to the phone as a Bluetooth HID input device, or null. */
	@SuppressLint("MissingPermission")
	fun connectedController(prefer: String? = null): BluetoothDevice?
	{
		if(!hasPermission())
			return null
		return try
		{
			val candidates = proxy?.connectedDevices?.filter {
				val n = it.name ?: ""
				n.contains("DualSense", true) || n.contains("Wireless Controller", true)
			}
			// NIXANI: with several controllers connected, `prefer` (e.g. "Edge") picks that one first.
			candidates?.firstOrNull { prefer != null && (it.name ?: "").contains(prefer, true) } ?: candidates?.firstOrNull()
		}
		catch(_: Throwable) { null }
	}

	/** Requests one input report (default Bluetooth 0x31). Returns the report including its id, or null. */
	fun requestInputReport(device: BluetoothDevice, reportId: Int = DualSenseStatusParser.REPORT_BT, timeoutMs: Long = 1500L, statusOnly: Boolean = false, feature: Boolean = false, extrasOnly: Boolean = false): ByteArray?
	{
		lastRequestDeferred = false
        lastRequestTimedOut = false
        val p = proxy ?: return null
		val method = getReportMethod ?: return null
		val pend = Pending(device, reportId, CountDownLatch(1), AtomicReference(null))
		if(extrasOnly && (feature || statusOnly || reportId != DualSenseEdge.REPORT_BT)) return null
        val reserved = if(extrasOnly) HidTransportGate.beginExtrasRequest() else HidTransportGate.beginReportRequest(statusOnly)
        if(!reserved) { lastRequestDeferred = true; return null }
		if(!pending.compareAndSet(null, pend)) {
            lastRequestDeferred = true
			if(!extrasOnly) HidTransportGate.end()
            HidTransportGate.finishReportRequest()
			return null
		}
		var submissionLocked = !extrasOnly
		try
		{
			val types = method.parameterTypes
			fun arg(index: Int, value: Int): Any = if(types[index] == Byte::class.javaPrimitiveType) value.toByte() else value
			val bufferSize = if(reportId == DualSenseStatusParser.REPORT_BT) 78 else 64
			val accepted = method.invoke(p, device, arg(1, if(feature) 3 else REPORT_TYPE_INPUT), arg(2, reportId), bufferSize) as? Boolean ?: false
            // Do not hold the output mutex for the ~40 ms broadcast callback.
            if(submissionLocked) HidTransportGate.end()
            submissionLocked = false
            if(!accepted)
			{
				logOnce("getReport(0x" + Integer.toHexString(reportId) + ") returned false")
				return null
			}
			if(!pend.latch.await(timeoutMs, TimeUnit.MILLISECONDS))
			{
				lastRequestTimedOut = true
                logOnce("timed out waiting for input report 0x" + Integer.toHexString(reportId))
				return null
			}
			lastPassiveNs = passive.get()?.atNs ?: lastPassiveNs
            return pend.result.get()
		}
		catch(e: Throwable)
		{
			val cause = e.cause ?: e
			if(cause is InterruptedException) { Thread.currentThread().interrupt(); return null }
			logOnce("getReport failed: " + cause.javaClass.simpleName + ": " + cause.message)
			return null
		}
		finally
		{
			pending.compareAndSet(pend, null)
            if(submissionLocked) HidTransportGate.end()
            HidTransportGate.finishReportRequest()
		}
	}

	fun close()
	{
		closed = true
		pending.getAndSet(null)?.latch?.countDown()
		if(receiverRegistered)
		{
			runCatching { appContext.unregisterReceiver(receiver) }
			receiverRegistered = false
		}
		receiverThread?.quitSafely()
		receiverThread = null
		try { proxy?.let { adapter?.closeProfileProxy(PROFILE_HID_HOST, it) } } catch(_: Throwable) {}
		proxy = null
		getReportMethod = null
	}

	private var lastFailure: String? = null
	private fun logOnce(reason: String)
	{
		if(reason != lastFailure)
		{
			lastFailure = reason
			log("DualSense card: Bluetooth input report unavailable: " + reason)
		}
	}

	private fun unavailable(reason: String): Boolean
	{
		if(!loggedUnavailable)
		{
			loggedUnavailable = true
			log("DualSense card: Bluetooth HID read unavailable: " + reason)
		}
		return false
	}

	private companion object
	{
		val profileWorker = Executors.newSingleThreadExecutor { task ->
			Thread(task, "DualSenseProfile").apply { isDaemon = true }
		}
		const val PROFILE_HID_HOST = 4
		const val REPORT_TYPE_INPUT = 1
		const val ACTION_REPORT = "android.bluetooth.input.profile.action.REPORT"
		const val EXTRA_REPORT = "android.bluetooth.BluetoothHidHost.extra.REPORT"
		const val EXTRA_REPORT_ID = "android.bluetooth.BluetoothHidHost.extra.REPORT_ID"
	}
}
