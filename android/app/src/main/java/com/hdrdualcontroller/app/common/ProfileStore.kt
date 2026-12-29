// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

import android.content.Context

/** Named local profiles. Switching a profile restores streaming and controller preferences only. */
class ProfileStore(context: Context)
{
	private val prefs = context.applicationContext.getSharedPreferences("first_sin_profiles", Context.MODE_PRIVATE)

	fun names(): List<String> = prefs.getString("names", "Default")!!.split('|').filter { it.isNotBlank() }
	fun active(): String = prefs.getString("active", "Default") ?: "Default"

	fun create(name: String)
	{
		val clean = name.trim().ifBlank { return }
		val next = (names() + clean).distinct()
		prefs.edit().putString("names", next.joinToString("|")).putString("active", clean).apply()
	}

	fun switchTo(name: String)
	{
		if(name in names()) prefs.edit().putString("active", name).apply()
	}
}
