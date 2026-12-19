// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

internal object HomeNetworkStatus {
	fun label(context: Context): String {
		val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return "Offline"
		val net = cm.activeNetwork ?: return "Offline"
		val caps = cm.getNetworkCapabilities(net) ?: return "Offline"
		return when {
			caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Home Wi-Fi"
			caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
			caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
			else -> "Online"
		}
	}

	fun online(label: String) = label != "Offline"
}
