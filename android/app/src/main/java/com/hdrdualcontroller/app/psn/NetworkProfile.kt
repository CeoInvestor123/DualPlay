package com.hdrdualcontroller.app.psn

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.hdrdualcontroller.app.lib.PsnHolepunch
import java.net.Inet4Address

/**
 * NIXANI: remembers per network (transport + gateway + subnet, never logged) whether a UPnP router answers, so the
 * PSN connection does not wait for a discovery that cannot succeed. Mobile data never has one.
 */
object NetworkProfile
{
	const val POLICY_UNKNOWN = 0
	const val POLICY_SKIP = 1
	const val POLICY_KNOWN_ROUTER = 2

	private const val PREFS = "nixani_network_profile"
	private const val MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

	class Info(val key: String, val cellular: Boolean, val label: String)

	fun current(context: Context): Info?
	{
		val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return null
		val net = cm.activeNetwork ?: return null
		val caps = cm.getNetworkCapabilities(net) ?: return null
		val cellular = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
		if(cellular)
			return Info("cell", true, "mobile data")
		val lp = cm.getLinkProperties(net) ?: return null
		val gateway = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway != null }?.gateway?.hostAddress ?: ""
		val local = lp.linkAddresses.firstOrNull { it.address is Inet4Address }
		val subnet = if(local != null) (local.address.hostAddress ?: "").substringBeforeLast('.') + "/" + local.prefixLength else ""
		val transport = when
		{
			caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
			caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
			else -> "other"
		}
		return Info(transport + ":" + gateway + ":" + subnet, false, transport)
	}

	fun policy(context: Context, info: Info?): Int
	{
		if(info == null)
			return POLICY_UNKNOWN
		if(info.cellular)
			return POLICY_SKIP
		val stored = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(info.key, null) ?: return POLICY_UNKNOWN
		val parts = stored.split(':')
		val at = parts.getOrNull(1)?.toLongOrNull() ?: return POLICY_UNKNOWN
		if(System.currentTimeMillis() - at > MAX_AGE_MS)
			return POLICY_UNKNOWN
		return if(parts[0] == "found") POLICY_KNOWN_ROUTER else POLICY_SKIP
	}

	fun describe(policy: Int, info: Info?) = when(policy)
	{
		POLICY_SKIP -> if(info?.cellular == true) "skip (mobile data)" else "skip (cached: no UPnP router on this network)"
		POLICY_KNOWN_ROUTER -> "router known on this network (cached), full wait"
		else -> "unknown network, background discovery with a short wait"
	}

	/** Stores the result of the last native UPnP discovery/probe for this network, if there was one. */
	fun record(context: Context, info: Info?)
	{
		if(info == null || info.cellular)
			return
		val result = PsnHolepunch.upnpLastResult()
		if(result < 0)
			return
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
			.putString(info.key, (if(result == 1) "found" else "none") + ":" + System.currentTimeMillis()).apply()
		PsnDiag.log("Connect: UPnP on this " + info.label + " network: " + (if(result == 1) "router found" else "no router") + " (cached for 7 days)")
	}
}
