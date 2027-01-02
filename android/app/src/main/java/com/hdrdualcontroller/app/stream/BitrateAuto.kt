package com.hdrdualcontroller.app.stream

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.telephony.TelephonyManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.os.SystemClock
import com.hdrdualcontroller.app.common.Preferences
import com.hdrdualcontroller.app.lib.ConnectVideoProfile
import com.hdrdualcontroller.app.psn.NetworkProfile

/**
 * NIXANI: Auto bitrate, Android side: reads the link (Wi-Fi link speed / signal / band, mobile data, ethernet), loads and stores the
 * outcome of the previous session per kind of network, and hands the "Bitrate:" log lines to the session log.
 */
object BitrateAuto
{
	private const val PREFS = "nixani_bitrate_auto"

	/** Lines for the session log, written when the native session exists (StreamSession.startSession). */
	@Volatile var pendingLog: List<String> = emptyList()
	/** The class key of the session being started, so the summary is stored under the same key. */
	@Volatile var currentClassKey: String? = null
	@Volatile var currentAway: Boolean = false
	/** Network family for historical path learning; identified LTE and NR are tracked separately. */
	@Volatile var currentAwayType: String? = null
	@Volatile var currentLaunchLink: Link? = null

	fun awayType(transport: AutoTransport) = if(transport == AutoTransport.CELLULAR) "mobile" else "wifi"

	// Old mobile-nr mixed NSA/SA samples; do not reuse them as SA evidence.
	private fun learnedKey(type: String, scope: String? = null) = "awayLearned|" +
        (scope?.let { "$it|" } ?: "") + (if(type == "mobile-nr") "mobile-nr-v49" else type)
    // Only a local hash is stored; the PSN DUID itself is never logged or exported.
    fun consoleScope(duid: String): String = "console:" +
        java.security.MessageDigest.getInstance("SHA-256").digest(duid.lowercase(java.util.Locale.ROOT).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    fun scopeFromClassKey(key: String?): String? = key?.takeIf { it.startsWith("away:console:") }
        ?.split(':')?.drop(1)?.take(2)?.joinToString(":")
    fun awayHistoryKey(family: String, scope: String?) = "away:" + (scope?.let { "$it:" } ?: "") + family
	private const val LEARNED_MAX_AGE_MS = 24L * 60 * 60 * 1000
	private const val UPLOAD_EVIDENCE_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

	// Clean received video payload is a lower bound, not a home upload speed test or cap.
	fun recordUploadEvidence(context: Context, kbps: Int) {
		if(kbps <= 0) return
		val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val existing = uploadEvidence(context) ?: 0
		if(kbps >= existing)
			prefs.edit().putInt("uploadEvidence", kbps).putLong("uploadEvidenceAt", System.currentTimeMillis()).apply()
	}
	fun uploadEvidence(context: Context): Int? {
		val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val age = System.currentTimeMillis() - prefs.getLong("uploadEvidenceAt", 0L)
		return prefs.getInt("uploadEvidence", 0).takeIf { it > 0 && age in 0..UPLOAD_EVIDENCE_MAX_AGE_MS }
	}

	fun loadLearned(context: Context, type: String, scope: String? = null): Int? {
		val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val key = learnedKey(type, scope)
		val value = prefs.getInt(key, 0).takeIf { it > 0 } ?: return null
		val now = System.currentTimeMillis()
		val at = prefs.getLong(key + "|at", 0L)
		if(at == 0L) prefs.edit().putLong(key + "|at", now).apply()
		return value.takeIf { at == 0L || now - at in 0..LEARNED_MAX_AGE_MS }
	}

	fun storeLearned(context: Context, type: String, kbps: Int, scope: String? = null)
	{
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(learnedKey(type, scope), kbps).putLong(learnedKey(type, scope) + "|at", System.currentTimeMillis()).apply()
	}

	/** Settings: forget the learned away estimates. */
	fun resetLearned(context: Context)
	{
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
		Preferences(context).bitrateAutoLast = 0
	}

	// Android's display-info callback can distinguish LTE-anchored 5G NSA when the OS exposes it.
	// Optional telemetry only: no extra permission prompt, and no subscriber identifiers are logged.
	private class RadioObserver : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
		@Volatile var info: TelephonyDisplayInfo? = null
		override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
			info = telephonyDisplayInfo
		}
	}
	private var observer: RadioObserver? = null
	private var observedManager: TelephonyManager? = null
	private var observedSubscription = Int.MIN_VALUE
	private var attemptedAtMs = -10000L

	@Synchronized
	fun beginRadioObservation(context: Context) {
		val app = context.applicationContext
		val subscription = runCatching { SubscriptionManager.getDefaultDataSubscriptionId() }.getOrDefault(-1)
		if(subscription == observedSubscription && observer != null) return
		val now = SystemClock.elapsedRealtime()
		if(subscription == observedSubscription && now - attemptedAtMs < 10000L) return
		observer?.let { old -> runCatching { observedManager?.unregisterTelephonyCallback(old) } }
		observer = null
		observedManager = null
		observedSubscription = subscription
		attemptedAtMs = now
		val manager = app.getSystemService(TelephonyManager::class.java) ?: return
		val selected = if(subscription >= 0) runCatching { manager.createForSubscriptionId(subscription) }.getOrDefault(manager) else manager
		observedManager = selected
		val callback = RadioObserver()
		if(runCatching { selected.registerTelephonyCallback(app.mainExecutor, callback) }.isSuccess)
			observer = callback
	}

	@Synchronized
	private fun readRadio(context: Context): String {
		beginRadioObservation(context)
		val reportedDisplay = observer?.info
		val type = runCatching { observedManager?.dataNetworkType }.getOrNull()?.takeIf { it != TelephonyManager.NETWORK_TYPE_UNKNOWN } ?: reportedDisplay?.networkType
		// Do not label LTE using stale display info from a different base radio.
		val display = reportedDisplay?.takeIf { it.networkType == type }
		return when {
			type == TelephonyManager.NETWORK_TYPE_NR -> "5G NR"
			type == TelephonyManager.NETWORK_TYPE_LTE && (display?.overrideNetworkType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_NSA ||
				display?.overrideNetworkType == TelephonyDisplayInfo.OVERRIDE_NETWORK_TYPE_NR_ADVANCED) -> "5G NSA"
			type == TelephonyManager.NETWORK_TYPE_LTE && display != null -> "4G LTE"
			type == TelephonyManager.NETWORK_TYPE_LTE -> "LTE (NSA unknown)"
			else -> "cellular"
		}
	}

	data class Link(val transport: AutoTransport, val linkMbps: Int?, val rssi: Int?, val freqMhz: Int?, val radio: String = "unknown", val networkHandle: Long? = null) {
		val label get() = when(transport) {
			AutoTransport.WIFI -> "Wi-Fi"
			AutoTransport.ETHERNET -> "Ethernet"
			AutoTransport.CELLULAR -> radio
			AutoTransport.UNKNOWN -> "Unknown"
		}
		val family get() = when {
			transport == AutoTransport.WIFI -> "wifi"
			transport == AutoTransport.ETHERNET -> "ethernet"
			transport == AutoTransport.UNKNOWN -> "unknown"
			radio == "5G NR" -> "mobile-nr"
			radio == "5G NSA" -> "mobile-nsa"
			radio == "4G LTE" -> "mobile-lte"
			else -> "mobile"
		}
	}

	fun readLink(context: Context): Link
	{
		val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return Link(AutoTransport.UNKNOWN, null, null, null)
		val net = cm.activeNetwork ?: return Link(AutoTransport.UNKNOWN, null, null, null)
		val caps = cm.getNetworkCapabilities(net) ?: return Link(AutoTransport.UNKNOWN, null, null, null)
		return when
		{
			caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ->
			{
				val info = caps.transportInfo as? WifiInfo
				val rx = info?.rxLinkSpeedMbps?.takeIf { it > 0 } ?: info?.linkSpeed?.takeIf { it > 0 }
				val capsMbps = caps.linkDownstreamBandwidthKbps.takeIf { it > 0 }?.let { (it / 1000).coerceAtLeast(1) }
				val reported = listOfNotNull(rx, capsMbps).maxOrNull()
				Link(AutoTransport.WIFI, reported, info?.rssi?.takeIf { it > -127 }, info?.frequency?.takeIf { it > 0 }, networkHandle = net.networkHandle)
			}
			caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Link(AutoTransport.ETHERNET, null, null, null, networkHandle = net.networkHandle)
			caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
				Link(AutoTransport.CELLULAR, caps.linkDownstreamBandwidthKbps.takeIf { it > 0 }?.let { (it / 1000).coerceAtLeast(1) }, null, null, readRadio(context), net.networkHandle)
			}
			else -> Link(AutoTransport.UNKNOWN, null, null, null)
		}
	}

	/** Chooses the bitrate for the session about to start. Manual bitrates (Settings) are used unchanged. */
	fun apply(context: Context, profile: ConnectVideoProfile, away: Boolean, consoleDuid: String? = null): ConnectVideoProfile
	{
		val prefs = Preferences(context)
		val manual = prefs.bitrate
        val thermal = StreamThermalGuard.readLevel(context)
        val device = StreamThermalGuard.deviceClass(context)
		currentAway = away
		currentLaunchLink = readLink(context)
		val queuedTune = prefs.autoTuneNextKbps.takeIf { it >= 2000 }
		val tuned = BitrateAutoLogic.pendingAutoTune(manual, queuedTune)
		if(queuedTune != null) prefs.autoTuneNextKbps = 0
		val awayHistory = if(away) {
            val link = currentLaunchLink ?: readLink(context)
            val network = runCatching { NetworkProfile.current(context) }.getOrNull()
            val scope = consoleDuid?.takeIf { it.isNotBlank() }?.let { consoleScope(it) }
            loadHistory(context, awayHistoryKey(if(link.transport == AutoTransport.CELLULAR) link.family else (network?.key ?: link.transport.name), scope))
        } else null
        val verified = awayHistory?.takeUnless { it.awayBadVerdict }?.awayVerifiedKbps ?: 0
        val awaySafetyCap = if(verified >= 10000) (verified * .8).toInt().coerceAtLeast(4500) else 4500
        val pathCap = if(away) minOf(prefs.bitrateAwayCapKbps, awaySafetyCap) else prefs.bitrateHomeCapKbps
        val launchHeight = if(away && verified < 12500) minOf(profile.height, 720) else profile.height
        fun safeProfile(rate: Int): ConnectVideoProfile = if(launchHeight < profile.height)
            profile.copy(width = 1280, height = launchHeight, bitrate = rate) else profile.copy(bitrate = rate)
		val expertCap = if(prefs.expertBitrateControls) pathCap else BitrateAutoLogic.MAX_KBPS
		val cap = if(away) minOf(expertCap, pathCap, BitrateAutoLogic.AWAY_MAX_KBPS) else expertCap
		if(manual != null)
		{
			val limit = ManualBitratePolicy.launchLimit(manual, pathCap, thermal, device)
            val adaptiveCap = if(away && prefs.bitrateAdaptive) {
                val link = currentLaunchLink ?: readLink(context)
                val network = runCatching { NetworkProfile.current(context) }.getOrNull()
                val scope = consoleDuid?.takeIf { it.isNotBlank() }?.let { consoleScope(it) }
                val key = awayHistoryKey(if(link.transport == AutoTransport.CELLULAR) link.family else (network?.key ?: link.transport.name), scope)
                val input = AutoInputs(true, link.transport, link.linkMbps, link.rssi, link.freqMhz,
                    profile.width, profile.height, profile.maxFPS, loadHistory(context, key))
                minOf(limit, BitrateAutoLogic.awayEvidenceCap(input), BitrateAutoLogic.linkCapKbps(input,
                    BitrateAutoLogic.ceilingKbps(profile.width, profile.height, profile.maxFPS)).first)
            } else limit
            val requested = BitrateAutoLogic.manualRequestKbps(manual, adaptiveCap).let { if(away) minOf(it, pathCap) else it }
			currentClassKey = null
			currentAwayType = null
			pendingLog = listOf("Bitrate: " + (if(prefs.bitrateAdaptive) "Adaptive start (measured congestion feedback)" else if(tuned != null) "Auto-tune" else "manual setting") + " " + requested + " kbps; " + (if(launchHeight < profile.height) 1280 else profile.width) + "x" + launchHeight + "@" + profile.maxFPS + " requested codec=" + profile.codec +
				"; ceiling " + adaptiveCap + " kbps; manual preference=" + (manual ?: "Auto") +
                (if(manual != null && queuedTune != null) "; ignored stale Auto-tune " + queuedTune + " kbps" else ""), "Thermal: launch status=${thermal.name.lowercase()}, device=$device; " +
                    (if(ManualBitratePolicy.requiresWarning(manual)) "experimental high manual preference=$manual kbps, protected launch limit=$limit kbps; severe/missing-monitor stop for live requests above 50 Mbps" else "normal manual request unchanged by thermal cap; critical protection remains active"))
			return safeProfile(requested)
		}
		val link = currentLaunchLink ?: readLink(context)
		val net = runCatching { NetworkProfile.current(context) }.getOrNull()
		val scope = consoleDuid?.takeIf { away && it.isNotBlank() }?.let { consoleScope(it) }
		val networkKey = if(link.transport == AutoTransport.CELLULAR) link.family else (net?.key ?: link.transport.name)
		val classKey = if(away) awayHistoryKey(networkKey, scope) else "local:" + networkKey
		currentClassKey = classKey
		val storedHistory = loadHistory(context, classKey)
        val history = if(away) storedHistory else
            BitrateAutoLogic.localHistoryForNetwork(storedHistory, link.networkHandle, net != null)
		val upload: Double? = null // Auto uses learned evidence, not a separate user-entered upload limit.
		val consoleTarget = if(away) loadConsoleTarget(context, classKey) else 0
		val awayTypeNow = link.family
		currentAwayType = if(away) awayTypeNow else null
		val learned = if(away) loadLearned(context, awayTypeNow, scope) else null
		val inputs = AutoInputs(away, link.transport, link.linkMbps, link.rssi, link.freqMhz, profile.width, profile.height, profile.maxFPS, history, upload, consoleTarget, learned, link.family, prefs.bitrateQualityPriority, cap, lanRttTargetMs = if(!away && prefs.lowLatency) 2 else 0, deviceClass = device, thermalLevel = thermal)
		val decided = BitrateAutoLogic.decide(inputs)
		val held = if(tuned != null) tuned else if(prefs.expertBitrateControls && prefs.holdBitrate && prefs.bitrateAutoLast > 0) prefs.bitrateAutoLast else decided.kbps
		val floor = if(prefs.expertBitrateControls && prefs.minimumBitrateEnabled) prefs.minimumBitrateKbps else 0
		val launchCap = if(away) minOf(cap, BitrateAutoLogic.awayEvidenceCap(inputs), BitrateAutoLogic.autoThermalCap(inputs),
            BitrateAutoLogic.linkCapKbps(inputs, BitrateAutoLogic.ceilingKbps(profile.width, profile.height, profile.maxFPS)).first,
            upload?.takeIf { it > 0 }?.let { (it * 800).toInt().coerceAtLeast(BitrateAutoLogic.MIN_KBPS) } ?: cap)
            else BitrateAutoLogic.localLaunchLimit(inputs)
        val candidate = maxOf(held, floor)
        val decision = decided.copy(kbps = if(away) candidate.coerceAtMost(launchCap) else BitrateAutoLogic.localAutoRequest(inputs, candidate),
            reason = decided.reason + (if(tuned != null) "; one-shot Auto-tune candidate $tuned kbps" else "") +
                (if(held != decided.kbps && tuned == null) "; expert hold candidate $held kbps" else "") +
                "; final candidate $candidate kbps")
        if(tuned != null) {
            // Keep one-shot tuning out of persistent Auto learning.
            currentClassKey = null
            currentAwayType = null
        }
		prefs.bitrateAutoLast = decision.kbps
		val lines = ArrayList<String>()
		lines += "Bitrate: " + (if(tuned != null) "Auto-tune" else "Auto chose") + " " + decision.kbps + " kbps for " + (if(launchHeight < profile.height) 1280 else profile.width) + "x" + launchHeight + "@" + profile.maxFPS + " requested codec=" + profile.codec +
			" (" + (if(away) "away from home over PSN" else "local network") + ", " + link.transport.name.lowercase() + ")"
		lines += "Bitrate: inputs: link=" + link.transport.name.lowercase() + " radio=" + link.radio + " linkSpeed=" + (link.linkMbps ?: -1) + " Mbps rssi=" + (link.rssi ?: 0) + " dBm freq=" + (link.freqMhz ?: 0) +
			" MHz; history=" + (if(history == null) "none for this network" else ("last " + history.level + " kbps, " + history.durationSec + " s, avg loss " +
			String.format(java.util.Locale.US, "%.2f", history.avgLossPercent) + "%, " + String.format(java.util.Locale.US, "%.1f", history.lostFramesPerMin) + " lost frames/min, peak " + history.peakMeasuredKbps + " kbps, rtt " + history.rttMs + " ms"))
		lines += "Bitrate: Auto ceiling " + launchCap + " kbps; link budget " + BitrateAutoLogic.linkCapKbps(inputs, BitrateAutoLogic.ceilingKbps(profile.width, profile.height, profile.maxFPS)).first +
            " kbps; protected local floor " + (if(away) 0 else BitrateAutoLogic.cleanLocalWifiFloor(inputs)) + " kbps; prior request " + (history?.level ?: "none") + "; expert cap " + cap + " kbps; manual preference=Auto; quality-priority=" + prefs.bitrateQualityPriority + "; actual encoder bitrate is console-controlled"
		lines += "Thermal: launch status=${thermal.name.lowercase()}, device=$device, Auto thermal budget=${BitrateAutoLogic.autoThermalCap(inputs)} kbps, prior peak=${history?.thermalPeakCode ?: -1}, prior monitored=${history?.thermalMonitored ?: false}; Android severity, not temperature"
        lines += "Bitrate: reason: " + decision.reason + (if(scope != null) "; console-specific history" else "")
		if(away)
			lines += "Bitrate: home upload speed setting: " + (if(upload == null) "not set (Auto uses path evidence and a conservative startup request)" else String.format(java.util.Locale.US, "%.1f", upload) + " Mbps, 80% = " + (upload * 800.0).toInt() + " kbps cap") +
				"; console target_bitrate from the previous session: " + (if(consoleTarget > 0) "" + consoleTarget + " kbps" else "unknown") +
				"; learned away estimate (" + awayTypeNow + "): " + (learned?.let { "" + it + " kbps" } ?: "none; see startup decision")
		if(away) lines += "Bitrate: observed home upload lower bound (video payload only, not a capacity cap): " + (uploadEvidence(context)?.let { "$it kbps" } ?: "unknown")
		if(away) lines += "Away safety: requested height=" + launchHeight + "p ceiling=" + pathCap + " kbps; verified same-path payload=" + verified + " kbps"
        pendingLog = lines
		return safeProfile(decision.kbps)
	}

	private fun loadHistory(context: Context, key: String): AutoHistory?
	{
		val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
		val s = prefs.getString(key, null) ?: return null
		val now = System.currentTimeMillis()
		val at = prefs.getLong(key + "|historyAt", 0L)
		if(at == 0L && key.startsWith("local:")) return null
		if(at == 0L) prefs.edit().putLong(key + "|historyAt", now).apply()
		else if(now - at !in 0..LEARNED_MAX_AGE_MS) return null
		val p = s.split('|')
		if(p.size < 6)
			return null
		return runCatching {
			val history = AutoHistory(p[0].toInt(), p[1].toInt(), p[2].toDouble(), p[3].toDouble(), p[4].toInt(), p[5].toInt(), p.getOrNull(7)?.toIntOrNull() ?: 0, p.getOrNull(8)?.toIntOrNull() ?: 0,
                p.getOrNull(9) == "probe49.13", p.getOrNull(10)?.toLongOrNull(), p.getOrNull(11)?.toIntOrNull() ?: -1, p.getOrNull(12) == "true", p.getOrNull(13) == "true", p.getOrNull(14)?.toIntOrNull() ?: 0, p.getOrNull(15) == "true", p.getOrNull(16)?.toIntOrNull() ?: 0)
			// Legacy totals mixed missing frames with keyframe skips. Retain valid history,
			// but do not penalize a clean LAN from an ambiguous legacy counter.
			if(key.startsWith("local:") && p.getOrNull(6) != "v53" && history.avgLossPercent < 0.5 && history.lostFramesPerMin > 30.0)
				history.copy(lostFramesPerMin = 5.0)
			else history
		}.getOrNull()
	}

	private fun loadConsoleTarget(context: Context, key: String): Int =
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(key + "|consoleTarget", 0)

	/** NIXANI v39: the lowest console target_bitrate seen in the finished session (kbps), for the next away Auto decision. */
	fun storeConsoleTarget(context: Context, key: String, kbps: Int)
	{
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(key + "|consoleTarget", kbps).apply()
	}

	/** Stores the outcome of a finished session for the next Auto decision. */
	fun store(context: Context, key: String, h: AutoHistory)
	{
        if(key.startsWith("away:") && !BitrateAutoLogic.shouldStoreAwayHistory(loadHistory(context, key), h)) return
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
			.putLong(key + "|historyAt", System.currentTimeMillis())
			.putString(key, h.level.toString() + "|" + h.durationSec + "|" + h.avgLossPercent + "|" + h.lostFramesPerMin + "|" + h.peakMeasuredKbps + "|" + h.rttMs + "|v53|" + h.loadedAckSamples + "|" + h.loadedHighRttSamples + "|" + (if(h.localProbeReady) "probe49.13" else "hold") + "|" + (h.probeNetworkHandle ?: "") + "|" + h.thermalPeakCode + "|" + h.thermalMonitored + "|" + h.processingPressure + "|" + h.awayVerifiedKbps + (if(key.startsWith("away:")) "|" + h.awayBadVerdict + "|" + h.awaySafeKbps else ""))
			.apply()
	}
}

