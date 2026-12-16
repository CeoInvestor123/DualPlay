package com.hdrdualcontroller.app.stream

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.telephony.TelephonyManager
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
	/** NIXANI v39: "wifi" or "mobile": the network type of the away session being started, for the learned estimate. */
	@Volatile var currentAwayType: String? = null

	fun awayType(transport: AutoTransport) = if(transport == AutoTransport.CELLULAR) "mobile" else "wifi"

	private fun learnedKey(type: String) = "awayLearned|" + type

	fun loadLearned(context: Context, type: String): Int? =
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(learnedKey(type), 0).takeIf { it > 0 }

	fun storeLearned(context: Context, type: String, kbps: Int)
	{
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(learnedKey(type), kbps).apply()
	}

	/** Settings: forget the learned away estimates. */
	fun resetLearned(context: Context)
	{
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(learnedKey("wifi")).remove(learnedKey("mobile")).apply()
	}

	private class Link(val transport: AutoTransport, val linkMbps: Int?, val rssi: Int?, val freqMhz: Int?, val radio: String = "unknown")

	private fun readLink(context: Context): Link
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
				Link(AutoTransport.WIFI, rx, info?.rssi?.takeIf { it > -127 }, info?.frequency?.takeIf { it > 0 })
			}
			caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Link(AutoTransport.ETHERNET, null, null, null)
			caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
				val radio = runCatching {
					when(context.getSystemService(TelephonyManager::class.java)?.dataNetworkType) {
						TelephonyManager.NETWORK_TYPE_NR -> "5G"
						TelephonyManager.NETWORK_TYPE_LTE -> "4G LTE"
						else -> "cellular"
					}
				}.getOrDefault("cellular")
				Link(AutoTransport.CELLULAR, caps.linkDownstreamBandwidthKbps.takeIf { it > 0 }?.let { (it / 1000).coerceAtLeast(1) }, null, null, radio)
			}
			else -> Link(AutoTransport.UNKNOWN, null, null, null)
		}
	}

	/** Chooses the bitrate for the session about to start. Manual bitrates (Settings) are used unchanged. */
	fun apply(context: Context, profile: ConnectVideoProfile, away: Boolean): ConnectVideoProfile
	{
		val prefs = Preferences(context)
		val manual = prefs.bitrate
		currentAway = away
		if(manual != null)
		{
			currentClassKey = null
			pendingLog = listOf("Bitrate: manual setting " + manual + " kbps (Auto is off); " + profile.width + "x" + profile.height + "@" + profile.maxFPS + " requested codec=" + profile.codec)
			return profile
		}
		val link = readLink(context)
		val net = runCatching { NetworkProfile.current(context) }.getOrNull()
		val classKey = (if(away) "away:" else "local:") + (net?.key ?: link.transport.name)
		currentClassKey = classKey
		val history = loadHistory(context, classKey)
		val upload = prefs.homeUploadMbps
		val consoleTarget = if(away) loadConsoleTarget(context, classKey) else 0
		val awayTypeNow = awayType(link.transport)
		currentAwayType = if(away) awayTypeNow else null
		val learned = if(away) loadLearned(context, awayTypeNow) else null
		val inputs = AutoInputs(away, link.transport, link.linkMbps, link.rssi, link.freqMhz, profile.width, profile.height, profile.maxFPS, history, upload, consoleTarget, learned)
		val decision = BitrateAutoLogic.decide(inputs)
		prefs.bitrateAutoLast = decision.kbps
		val lines = ArrayList<String>()
		lines += "Bitrate: Auto chose " + decision.kbps + " kbps for " + profile.width + "x" + profile.height + "@" + profile.maxFPS + " requested codec=" + profile.codec +
			" (" + (if(away) "away from home over PSN" else "local network") + ", " + link.transport.name.lowercase() + ")"
		lines += "Bitrate: inputs: link=" + link.transport.name.lowercase() + " radio=" + link.radio + " linkSpeed=" + (link.linkMbps ?: -1) + " Mbps rssi=" + (link.rssi ?: 0) + " dBm freq=" + (link.freqMhz ?: 0) +
			" MHz; history=" + (if(history == null) "none for this network" else ("last " + history.level + " kbps, " + history.durationSec + " s, avg loss " +
			String.format(java.util.Locale.US, "%.2f", history.avgLossPercent) + "%, " + String.format(java.util.Locale.US, "%.1f", history.lostFramesPerMin) + " lost frames/min, peak " + history.peakMeasuredKbps + " kbps, rtt " + history.rttMs + " ms"))
		lines += "Bitrate: reason: " + decision.reason
		if(away)
			lines += "Bitrate: home upload speed setting: " + (if(upload == null) "not set (away Auto starts at 8000 kbps)" else String.format(java.util.Locale.US, "%.1f", upload) + " Mbps, 70% = " + (upload * 700.0).toInt() + " kbps cap") +
				"; console target_bitrate from the previous session: " + (if(consoleTarget > 0) "" + consoleTarget + " kbps" else "unknown") +
				"; learned away estimate (" + awayTypeNow + "): " + (learned?.let { "" + it + " kbps" } ?: "none, starting at 8000 kbps")
		pendingLog = lines
		return profile.copy(bitrate = decision.kbps)
	}

	private fun loadHistory(context: Context, key: String): AutoHistory?
	{
		val s = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null) ?: return null
		val p = s.split('|')
		if(p.size < 6)
			return null
		return runCatching {
			AutoHistory(p[0].toInt(), p[1].toInt(), p[2].toDouble(), p[3].toDouble(), p[4].toInt(), p[5].toInt())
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
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
			.putString(key, h.level.toString() + "|" + h.durationSec + "|" + h.avgLossPercent + "|" + h.lostFramesPerMin + "|" + h.peakMeasuredKbps + "|" + h.rttMs)
			.apply()
	}
}
