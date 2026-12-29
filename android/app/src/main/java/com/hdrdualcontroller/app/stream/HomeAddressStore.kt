// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import android.content.Context

/** Last LAN address seen for a registered console. Used only by Try home first. */
internal class HomeAddressStore(context: Context)
{
	private val prefs = context.applicationContext.getSharedPreferences("home_addresses", Context.MODE_PRIVATE)

	fun remember(key: String, address: String)
	{
		if(key.isBlank() || address.isBlank()) return
		prefs.edit().putString(key, address).apply()
	}

	fun last(key: String): String? = prefs.getString(key, null)?.takeIf { it.isNotBlank() }
}
