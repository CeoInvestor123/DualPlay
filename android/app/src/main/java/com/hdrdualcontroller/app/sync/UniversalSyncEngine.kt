// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.sync

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import com.hdrdualcontroller.app.common.ConsoleAppearanceStore
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.input.ControllerLayout
import com.hdrdualcontroller.app.ui.theme.AppearancePersistence
import com.hdrdualcontroller.app.ui.theme.AppearanceStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal class UniversalSyncEngine(private val context: Context)
{
	data class Peer(val name: String, val host: String, val port: Int)

	data class State(
		val running: Boolean = false,
		val advertising: Boolean = false,
		val peers: List<Peer> = emptyList(),
		val pairingCode: String = "",
		val pairedName: String? = null,
		val pairedHost: String? = null,
		val status: String = "Not paired",
		val lastError: String? = null,
        val logTransferStatus: String? = null
	)

	private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
	private val _state = MutableStateFlow(load())
	val state: StateFlow<State> = _state
	private var nsd: NsdManager? = null
	@Volatile private var server: ServerSocket? = null
    @Volatile private var udpSocket: DatagramSocket? = null
    private val clientSlots = Semaphore(2)
	private var multicast: WifiManager.MulticastLock? = null
    @Volatile var receiveSessionLogs = false
    @Volatile private var uiOpen = false
    fun openUi() { uiOpen = true; start() }
    fun closeUi() { uiOpen = false; if(!receiveSessionLogs) stop() }
    fun setBackgroundReceive(enabled: Boolean) {
        receiveSessionLogs = enabled
        if(enabled) start() else if(!uiOpen) stop()
    }
    private val outbox get() = java.io.File(context.filesDir, "sync-pending-wire")
    private var retryTask: java.util.concurrent.ScheduledFuture<*>? = null
    @Synchronized fun resumeOutbox() {
        if(!outbox.isFile) return
        _state.update { it.copy(logTransferStatus = "Waiting for phone") }
        if(retryTask?.isDone == false) return
        retryTask = retryExecutor.scheduleWithFixedDelay({
            if(outbox.isFile) sendLatestSessionLog(retry = true)
        }, 10, 20, TimeUnit.SECONDS)
    }
    @Synchronized private fun clearOutbox() {
        outbox.delete()
        retryTask?.cancel(false); retryTask = null
    }
	private val deviceId = prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
		prefs.edit().putString("device_id", it).apply()
	}

	fun start(): Unit = synchronized(lifecycleLock) {
        if(_state.value.running) return@synchronized
        // A newly opened settings pane must not race its predecessor's async disposal.
        activeEngine?.takeIf { it !== this }?.stop()
        activeEngine = this
		val code = UniversalSyncProtocol.pairingCode(deviceId + Build.MODEL)
		val wifiAvailable = wifiAvailable()
		val nsdAvailable = nsdAvailable()
		val opened = UniversalSyncOpenPolicy.opened(code, prefs.getString("paired_name", null), wifiAvailable, nsdAvailable)
		_state.value = _state.value.copy(
			running = true,
			pairingCode = code,
			status = if(opened.status == "Not paired" || opened.status.startsWith("Paired")) honestStatus() else opened.status,
			lastError = opened.lastError
		)
		try { acquireMulticast() } catch(t: Throwable) { Log.w("DualPlay", "Universal Sync multicast: ${t.message}") }
		try { startServer() } catch(t: Throwable) {
			Log.w("DualPlay", "Universal Sync server start: ${t.message}")
			_state.value = _state.value.copy(lastError = t.message ?: "Sync server unavailable")
		}
		try { startNsd() } catch(t: Throwable) {
			Log.w("DualPlay", "Universal Sync NSD start: ${t.message}")
			_state.value = _state.value.copy(status = UniversalSyncOpenPolicy.opened(code, prefs.getString("paired_name", null), wifiAvailable, false).status)
		}
		try { startUdpListen() } catch(t: Throwable) { Log.w("DualPlay", "Universal Sync UDP start: ${t.message}") }
	}

	fun stop(): Unit = synchronized(lifecycleLock) {
        receiveSessionLogs = false
		_state.value = _state.value.copy(running = false, advertising = false)
		runCatching { server?.close() }
		server = null
        runCatching { udpSocket?.close() }
        udpSocket = null
		runCatching { nsd?.unregisterService(registration) }
		runCatching { nsd?.stopServiceDiscovery(discovery) }
		runCatching { multicast?.release() }
		multicast = null
        if(activeEngine === this) activeEngine = null
	}

	fun pair(peer: Peer, code: String): Boolean
	{
		return try
		{
			Socket().use { socket ->
				socket.connect(InetSocketAddress(peer.host, peer.port), 2500)
                socket.soTimeout = 10_000
				val writer = PrintWriter(socket.getOutputStream(), true)
				val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
				writer.println("PAIR $code ${Build.MODEL}")
				val reply = reader.readLine() ?: return false
				if(!reply.startsWith("OK "))
				{
					_state.value = _state.value.copy(lastError = "Pairing rejected", status = "Not paired")
					return false
				}
				val secret = reply.removePrefix("OK ").trim()
                clearOutbox()
				prefs.edit()
					.putString("paired_name", peer.name)
					.putString("paired_host", peer.host)
					.putInt("paired_port", peer.port)
					.putString("paired_secret", secret)
					.apply()
				_state.value = _state.value.copy(pairedName = peer.name, pairedHost = peer.host, status = "Paired · ${peer.name}", lastError = null)
				true
			}
		}
		catch(t: Throwable)
		{
			_state.value = _state.value.copy(lastError = t.message ?: "Pair failed", status = honestStatus())
			false
		}
	}

	fun pairManual(host: String, code: String): Boolean =
		pair(Peer(host, host, UniversalSyncProtocol.PORT), code)

	fun syncNow(toggles: UniversalSyncProtocol.Toggles): Boolean
	{
		val host = prefs.getString("paired_host", null) ?: run {
			_state.value = _state.value.copy(status = "Not paired", lastError = "No paired device")
			return false
		}
		val port = prefs.getInt("paired_port", UniversalSyncProtocol.PORT)
		val secret = prefs.getString("paired_secret", null) ?: return false
		return try
		{
			val payload = UniversalSyncProtocol.applyToggles(collectLocal(), toggles)
			val body = UniversalSyncProtocol.serialize(payload)
			if(UniversalSyncProtocol.containsSecret(body))
				throw IllegalStateException("Refusing to sync secret fields")
			Socket().use { socket ->
				socket.connect(InetSocketAddress(host, port), 2500)
                socket.soTimeout = 10_000
				val writer = PrintWriter(socket.getOutputStream(), true)
				val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
				val mac = UniversalSyncProtocol.hmac(secret, body)
				writer.println("SYNC $mac")
				body.lineSequence().forEach { writer.println(it) }
				writer.println("END")
				val reply = reader.readLine()
				if(reply != "OK")
				{
					_state.value = _state.value.copy(lastError = "Sync rejected", status = honestStatus())
					return false
				}
			}
			_state.value = _state.value.copy(status = "Paired · ${prefs.getString("paired_name", host)} · last sync ok", lastError = null)
			true
		}
		catch(t: Throwable)
		{
			_state.value = _state.value.copy(lastError = t.message ?: "Sync failed", status = honestStatus())
			false
		}
	}

    /** Explicit one-way send of every retained local diagnostic. Only an authenticated
     * acknowledgement of the complete encrypted bundle counts as delivery. */
    fun sendLatestSessionLog(retry: Boolean = false): Boolean {
        fun updateTransfer(status: String?, error: String? = null) {
            _state.update { it.copy(logTransferStatus = status, lastError = error) }
        }
        if(!sendingDiagnostics.compareAndSet(false, true)) {
            if(!retry) updateTransfer("Waiting for phone", "A diagnostics transfer is already running")
            return false
        }
        try {
            val host = prefs.getString("paired_host", null)
                ?: error("No paired device. Pair both devices in Universal Sync first.")
            val secret = prefs.getString("paired_secret", null)
                ?: error("Pairing is incomplete. Pair both devices again.")
            val compressed = true
            val wire = if(outbox.isFile) outbox.readText() else {
                if(retry) return false
                updateTransfer("Preparing combined local session diagnostics…")
                val report = com.hdrdualcontroller.app.ui.settings.SessionReport.syncBundle(context)
                val sealed = SessionLogSync.sealCompressed(secret, report)
                check(prefs.getString("paired_secret", null) == secret && prefs.getString("paired_host", null) == host)
                val temp = java.io.File(context.filesDir, "sync-pending-wire.tmp")
                temp.writeText(sealed)
                check(temp.renameTo(outbox)) { "Could not queue diagnostics" }
                sealed
            }
            resumeOutbox()
            check(prefs.getString("paired_secret", null) == secret && prefs.getString("paired_host", null) == host)
            updateTransfer("Sending complete encrypted diagnostics…")
            Socket().use { socket ->
                // Read and write are bounded: SO_TIMEOUT only covers reads.
                val deadline = transferTimeout.schedule({ runCatching { socket.close() } }, 45, TimeUnit.SECONDS)
                try {
                    socket.connect(InetSocketAddress(host, prefs.getInt("paired_port", UniversalSyncProtocol.PORT)), 2500)
                    socket.soTimeout = 30_000
                    val writer = PrintWriter(socket.getOutputStream(), true)
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    writer.println((if(compressed) "LOGSYNC3 " else "LOGSYNC2 ") + wire.length)
                    writer.print(wire)
                    writer.flush()
                    check(!writer.checkError()) { "Could not send complete diagnostics" }
                    updateTransfer("Waiting for verified delivery…")
                    val receipt = reader.readLine()
                    check(receipt != "NO STORAGE") {
                        "The receiver has too many saved reports. Remove an old received report and retry."
                    }
                    check(receipt == "OK " + SessionLogSync.receipt(secret, wire)) {
                        "Peer did not accept the bundle. Update both devices to the same current build, open Universal Sync on the receiver and enable Receive session logs."
                    }
                } finally { deadline.cancel(false) }
            }
            check(prefs.getString("paired_secret", null) == secret && prefs.getString("paired_host", null) == host)
            clearOutbox()
            _state.update { it.copy(status = honestStatus() + " · diagnostics bundle sent",
                logTransferStatus = "Sent · verified receipt", lastError = null) }
            return true
        } catch(t: Exception) {
            if(outbox.isFile) { updateTransfer("Waiting for phone", null); resumeOutbox() } else updateTransfer(null, t.message ?: "Session log transfer failed")
            return false
        } finally { sendingDiagnostics.set(false) }
    }

	fun unpair()
	{
        clearOutbox()
		prefs.edit().remove("paired_name").remove("paired_host").remove("paired_port").remove("paired_secret").apply()
		_state.value = _state.value.copy(pairedName = null, pairedHost = null, status = "Not paired")
	}

	private fun honestStatus(): String
	{
		val name = prefs.getString("paired_name", null)
		return if(name.isNullOrBlank()) "Not paired" else "Paired · $name"
	}

	private fun load(): State
	{
		val name = prefs.getString("paired_name", null)
		return State(pairedName = name, pairedHost = prefs.getString("paired_host", null), status = if(name.isNullOrBlank()) "Not paired" else "Paired · $name")
	}

	private fun collectLocal(): UniversalSyncProtocol.Payload
	{
		val appearance = AppearancePersistence.encode(AppearanceStore.get(context).current())
		val consolePrefs = context.getSharedPreferences(ConsoleAppearanceStore.PREFS, Context.MODE_PRIVATE)
		val consoles = consolePrefs.all.mapNotNull { (k, v) -> v?.toString()?.let { k to it } }.toMap()
		val preferences = Preferences(context)
		val profiles = com.hdrdualcontroller.app.common.ProfileStore(context)
		val controller = ControllerLayout.entries.associate { layout ->
			"profile_${layout.name.lowercase()}" to preferences.controllerProfile(layout)
		} + mapOf(
			"layout" to preferences.controllerLayout,
			"processing_hz" to preferences.controllerProcessingHz.toString(),
			"named_profiles" to profiles.names().joinToString("|"),
			"active_profile" to profiles.active()
		)
		val streaming = mapOf(
			"resolution" to preferences.resolution.value,
			"fps" to preferences.fps.value,
			"codec" to preferences.codec.value,
			"bitrate" to (preferences.bitrate ?: 0).toString()
		)
		return UniversalSyncProtocol.Payload(appearance, consoles, controller, streaming)
	}

	private fun applyRemote(payload: UniversalSyncProtocol.Payload)
	{
		if(payload.appearance.isNotEmpty())
			AppearanceStore.get(context).apply(AppearancePersistence.decode(payload.appearance))
		if(payload.consoles.isNotEmpty())
		{
			val editor = context.getSharedPreferences(ConsoleAppearanceStore.PREFS, Context.MODE_PRIVATE).edit()
			payload.consoles.forEach { (k, v) ->
				if(UniversalSyncProtocol.isSecretKey(k)) return@forEach
				v.toIntOrNull()?.let { editor.putInt(k, it) } ?: editor.putString(k, v)
			}
			editor.apply()
		}
		if(payload.controller.isNotEmpty())
		{
			val preferences = Preferences(context)
			payload.controller["layout"]?.let { preferences.controllerLayout = it }
			payload.controller["processing_hz"]?.toIntOrNull()?.let { preferences.controllerProcessingHz = it }
			val store = com.hdrdualcontroller.app.common.ProfileStore(context)
			payload.controller["named_profiles"]?.split('|')?.filter { it.isNotBlank() }?.forEach { store.create(it) }
			payload.controller["active_profile"]?.let { store.switchTo(it) }
			ControllerLayout.entries.forEach { layout ->
				payload.controller["profile_${layout.name.lowercase()}"]?.let { preferences.setControllerProfile(layout, it) }
			}
		}
		if(payload.streaming.isNotEmpty())
		{
			val preferences = Preferences(context)
			payload.streaming["resolution"]?.let { value -> Preferences.Resolution.values().firstOrNull { it.value == value }?.let { preferences.resolution = it } }
			payload.streaming["fps"]?.let { value -> Preferences.FPS.values().firstOrNull { it.value == value }?.let { preferences.fps = it } }
			payload.streaming["codec"]?.let { value -> Preferences.Codec.values().firstOrNull { it.value == value }?.let { preferences.codec = it } }
			payload.streaming["bitrate"]?.toIntOrNull()?.let { preferences.bitrate = if(it == 0) null else it }
		}
	}

    // Called on the IO dispatcher. Bind before publishing the socket so a fast
    // navigation away cannot leak an asynchronously-created listener.
    private fun startServer() {
        val ss = ServerSocket()
        try {
            ss.reuseAddress = true
            ss.bind(InetSocketAddress(UniversalSyncProtocol.PORT))
            server = ss
            _state.update { it.copy(advertising = true) }
            thread(name = "firstsin-sync-tcp", isDaemon = true) {
                try {
                    while(_state.value.running && !ss.isClosed) {
                        val socket = try { ss.accept() } catch(_: Exception) { break }
                        if(!clientSlots.tryAcquire()) { socket.close(); continue }
                        thread(name = "firstsin-sync-client", isDaemon = true) {
                            val deadline = transferTimeout.schedule({ runCatching { socket.close() } }, 45, TimeUnit.SECONDS)
                            try { handleClient(socket) }
                            catch(e: Exception) { Log.w("DualPlay", "Universal Sync client: ${e.message}") }
                            finally { deadline.cancel(false); clientSlots.release() }
                        }
                    }
                } finally { runCatching { ss.close() } }
            }
        } catch(e: Exception) {
            runCatching { ss.close() }
            throw e
        }
    }

	private fun handleClient(socket: Socket)
	{
		socket.use {
			val reader = BufferedReader(InputStreamReader(it.getInputStream()))
			val writer = PrintWriter(it.getOutputStream(), true)
			it.soTimeout = 30_000
			val line = SessionLogSync.readHeader(reader) ?: return
            if(!_state.value.running) return
			when
			{
				line.startsWith("PAIR ") ->
				{
					val parts = line.split(' ')
					val code = parts.getOrNull(1).orEmpty()
					if(!uiOpen || code != _state.value.pairingCode)
					{
						writer.println("NO")
						return
					}
					clearOutbox()
                    val secret = UniversalSyncProtocol.hmac(deviceId, code + System.currentTimeMillis())
					val peerName = parts.drop(2).joinToString(" ").ifBlank { it.inetAddress.hostAddress ?: "peer" }
					prefs.edit().putString("paired_name", peerName).putString("paired_host", it.inetAddress.hostAddress)
						.putInt("paired_port", UniversalSyncProtocol.PORT).putString("paired_secret", secret).apply()
					_state.value = _state.value.copy(pairedName = peerName, pairedHost = it.inetAddress.hostAddress, status = "Paired · $peerName")
					writer.println("OK $secret")
				}

                line.startsWith("LOGSYNC1 ") || line.startsWith("LOGSYNC2 ") || line.startsWith("LOGSYNC3 ") -> {
                    val compressed = line.startsWith("LOGSYNC3 ")
                    val bundleTransfer = compressed || line.startsWith("LOGSYNC2 ")
                    val secret = prefs.getString("paired_secret", null)
                    val pairedHost = prefs.getString("paired_host", null)
                    val size = line.substringAfter(' ').toIntOrNull()
                    if(!receiveSessionLogs || !_state.value.running || secret == null || pairedHost != it.inetAddress.hostAddress ||
                        size == null || size !in 1..SessionLogSync.MAX_WIRE) {
                        writer.println("NO")
                        return
                    }
                    try {
                        _state.update { it.copy(logTransferStatus = "Receiving complete diagnostics…", lastError = null) }
                        val chars = CharArray(size)
                        var count = 0
                        while(count < size) {
                            val n = reader.read(chars, count, size - count)
                            check(n > 0)
                            count += n
                        }
                        val wire = String(chars)
                        val text = com.hdrdualcontroller.app.common.LogRedactor.redactSession(if(compressed) SessionLogSync.openCompressed(secret, wire) else SessionLogSync.open(secret, wire))
                        check(bundleTransfer == SessionLogSync.isBundle(text))
                        check(receiveSessionLogs && _state.value.running && prefs.getString("paired_secret", null) == secret)
                        val manager = com.hdrdualcontroller.app.common.LogManager(context)
                        val phone = context.getSystemService(android.app.UiModeManager::class.java)?.currentModeType != android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
                        val mergedText = if(bundleTransfer && phone) {
                            val phoneLog = java.io.File(context.filesDir, com.hdrdualcontroller.app.psn.PsnDiag.FILE_NAME)
                            val local = runCatching { if(phoneLog.isFile && phoneLog.length() <= SessionLogSync.MAX_BYTES)
                                com.hdrdualcontroller.app.common.LogRedactor.redactSession(phoneLog.readText()).trimEnd() else "" }.getOrDefault("")
                            val appended = SessionLogSync.withContents(text.trimEnd() + "\n\n===== RECEIVER PHONE: redacted nixani-psn-log =====\n" + local + "\n")
                            if(local.isNotEmpty() && appended.toByteArray(Charsets.UTF_8).size <= SessionLogSync.MAX_BUNDLE_BYTES) appended else text
                        } else text
                        val stored = SessionLogSync.storeReceived(
                            manager.baseDir, mergedText, identity = text,
                            stillAllowed = { receiveSessionLogs && _state.value.running && prefs.getString("paired_secret", null) == secret })
                        if(!stored) {
                            writer.println("NO STORAGE")
                            _state.update { it.copy(logTransferStatus = null, lastError = "Received report storage is full. Remove an old received report in Session Logs.") }
                            return
                        }
                        writer.println("OK " + SessionLogSync.receipt(secret, wire))
                        SyncReceiveService.notifyReceived(context, prefs.getString("paired_name", null), SessionLogSync.receivedFile(manager.baseDir, text))
                        val download = if(bundleTransfer) runCatching {
                            com.hdrdualcontroller.app.ui.settings.SessionReport.saveReceivedBundle(context, SessionLogSync.receivedFile(manager.baseDir, text).readText())
                        }.getOrNull() else null
                        _state.update { it.copy(status = honestStatus() + (if(bundleTransfer) " · diagnostics bundle received" else " · session log received"),
                            logTransferStatus = if(download != null) "Complete diagnostics received: Downloads/First Sin/$download"
                            else if(bundleTransfer) "Complete diagnostics stored. Open Session Logs to export the combined bundle."
                            else "Session log received.", lastError = null) }
                    } catch(_: Exception) {
                        writer.println("NO")
                        _state.update { it.copy(logTransferStatus = null, lastError = "Session log transfer rejected") }
                    }
                }
				line.startsWith("SYNC ") ->
				{
                    if(!uiOpen) { writer.println("NO"); return }
					val mac = line.removePrefix("SYNC ").trim()
					val lines = ArrayList<String>()
					while(true)
					{
						val next = reader.readLine() ?: break
						if(next == "END") break
						lines += next
					}
					val body = lines.joinToString("\n")
					val secret = prefs.getString("paired_secret", null)
					if(secret == null || UniversalSyncProtocol.hmac(secret, body) != mac || UniversalSyncProtocol.containsSecret(body))
					{
						writer.println("NO")
						return
					}
					applyRemote(UniversalSyncProtocol.parse(body))
					writer.println("OK")
					_state.value = _state.value.copy(status = honestStatus() + " · received sync")
				}
			}
		}
	}

	private val registration = object: NsdManager.RegistrationListener
	{
		override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
		override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
		override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
		override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
	}

    private fun rememberPeer(peer: Peer) {
        _state.update { state ->
            val existing = state.peers.firstOrNull { it.host == peer.host && it.port == peer.port }
            // Do not alternate labels or order on every UDP heartbeat / NSD callback.
            val stable = existing?.takeIf { it.name != it.host } ?: peer.copy(name = peer.name.removePrefix("FirstSin-"))
            val peers = (state.peers.filterNot { it.host == peer.host && it.port == peer.port } + stable)
                .sortedWith(compareBy<Peer> { it.host }.thenBy { it.port })
            if(peers == state.peers) state else state.copy(peers = peers)
        }
    }

	private val discovery = object: NsdManager.DiscoveryListener
	{
		override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
		override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
		override fun onDiscoveryStarted(serviceType: String) {}
		override fun onDiscoveryStopped(serviceType: String) {}
		override fun onServiceFound(serviceInfo: NsdServiceInfo)
		{
			nsd?.resolveService(serviceInfo, object: NsdManager.ResolveListener
			{
				override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
				override fun onServiceResolved(info: NsdServiceInfo)
				{
					val host = info.host?.hostAddress ?: return
					if(host == localAddress()) return
					val peer = Peer(info.serviceName ?: host, host, info.port)
                    rememberPeer(peer)
				}
			})
		}
		override fun onServiceLost(serviceInfo: NsdServiceInfo)
		{
			_state.value = _state.value.copy(peers = _state.value.peers.filterNot { it.name == serviceInfo.serviceName?.removePrefix("FirstSin-") })
		}
	}

	private fun startNsd()
	{
		try
		{
			val manager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
			if(manager == null)
			{
				_state.value = _state.value.copy(status = UniversalSyncOpenPolicy.opened(_state.value.pairingCode, prefs.getString("paired_name", null), wifiAvailable(), false).status)
				return
			}
			nsd = manager
			val info = NsdServiceInfo().apply {
				serviceName = "FirstSin-${Build.MODEL}".take(40)
				serviceType = UniversalSyncProtocol.SERVICE_TYPE
				port = UniversalSyncProtocol.PORT
			}
			manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, registration)
			manager.discoverServices(UniversalSyncProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
		}
		catch(t: Throwable)
		{
			Log.w("DualPlay", "Universal Sync NSD: ${t.message}")
			_state.value = _state.value.copy(status = UniversalSyncOpenPolicy.opened(_state.value.pairingCode, prefs.getString("paired_name", null), wifiAvailable(), false).status)
		}
	}

	private fun startUdpListen()
	{
        val udp = DatagramSocket(null)
        try {
            udp.reuseAddress = true
            udp.broadcast = true
            udp.soTimeout = 1500
            udp.bind(InetSocketAddress(UniversalSyncProtocol.UDP_PORT))
            udpSocket = udp
        } catch(e: Exception) {
            udp.close()
            throw e
        }
		thread(name = "firstsin-sync-udp", isDaemon = true) {
			try
			{
				udp.use { socket ->
					val buf = ByteArray(256)
					var lastBeacon = 0L
					while(_state.value.running && !socket.isClosed)
					{
						val now = System.currentTimeMillis()
						if(now - lastBeacon > 2000)
						{
							lastBeacon = now
							val msg = "FS44 ${Build.MODEL} ${UniversalSyncProtocol.PORT}".toByteArray()
							runCatching {
								socket.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), UniversalSyncProtocol.UDP_PORT))
							}
						}
						try
						{
							val packet = DatagramPacket(buf, buf.size)
							socket.receive(packet)
							val text = String(packet.data, 0, packet.length)
							if(!text.startsWith("FS44 ")) continue
							val host = packet.address.hostAddress ?: continue
							if(host == localAddress()) continue
							val name = text.removePrefix("FS44 ").substringBeforeLast(' ')
							val peer = Peer(name.ifBlank { host }, host, UniversalSyncProtocol.PORT)
                            rememberPeer(peer)
						}
						catch(_: Throwable) { }
					}
				}
			}
			catch(t: Throwable)
			{
				Log.w("DualPlay", "Universal Sync UDP: ${t.message}")
			}
		}
	}

	private fun acquireMulticast()
	{
		try
		{
			val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
			multicast = wifi.createMulticastLock("firstsin-sync").also { it.setReferenceCounted(false); it.acquire() }
		}
		catch(_: Throwable) { }
	}

	private fun wifiAvailable(): Boolean = try
	{
		val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
		wifi?.isWifiEnabled == true && (wifi.connectionInfo?.ipAddress ?: 0) != 0
	} catch(_: Throwable) { false }

	private fun nsdAvailable(): Boolean = try
	{
		context.applicationContext.getSystemService(Context.NSD_SERVICE) != null
	} catch(_: Throwable) { false }

	fun pairingQrText(): String? = localAddress()?.let { SyncPairQr.encode(it, _state.value.pairingCode) }

	private fun localAddress(): String?
	{
		return try
		{
			val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
			val ip = wifi.connectionInfo?.ipAddress ?: 0
			if(ip == 0) null else InetAddress.getByAddress(
				byteArrayOf(ip.toByte(), (ip shr 8).toByte(), (ip shr 16).toByte(), (ip shr 24).toByte())
			).hostAddress
		} catch(_: Throwable) { null }
	}

	companion object
	{
		const val PREFS = "firstSinUniversalSync"
        private val lifecycleLock = Any()
        private var activeEngine: UniversalSyncEngine? = null
        @Volatile private var shared: UniversalSyncEngine? = null
        @Synchronized fun get(context: Context): UniversalSyncEngine =
            shared ?: UniversalSyncEngine(context.applicationContext).also { shared = it; it.resumeOutbox() }
        private val retryExecutor = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "firstsin-sync-retry").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
        private val sendingDiagnostics = AtomicBoolean(false)
        private val transferTimeout = ScheduledThreadPoolExecutor(1) { task ->
            Thread(task, "firstsin-sync-deadline").apply { isDaemon = true }
        }.apply { removeOnCancelPolicy = true }
	}
}

