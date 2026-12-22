// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

import android.content.Context
import android.content.SharedPreferences

/** Presentation-only console labels and accents. Never stores PINs, keys, or PSN tokens. */
data class ConsoleAppearance(
	val displayName: String? = null,
	val accentArgb: Int? = null,
	val artwork: String = ARTWORK_AUTO
)
{
	companion object
	{
		const val ARTWORK_AUTO = "auto"
		const val ARTWORK_PS5 = "ps5"
		const val ARTWORK_PS4 = "ps4"
	}
}

class ConsoleAppearanceStore(context: Context)
{
	private val prefs: SharedPreferences =
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

	fun get(consoleKey: String): ConsoleAppearance
	{
		if(consoleKey.isBlank()) return ConsoleAppearance()
		val name = prefs.getString("$consoleKey.name", null)?.trim()?.takeIf { it.isNotEmpty() }
		val accent = if(prefs.contains("$consoleKey.accent")) prefs.getInt("$consoleKey.accent", 0) else null
		val artwork = prefs.getString("$consoleKey.artwork", ConsoleAppearance.ARTWORK_AUTO)
			?: ConsoleAppearance.ARTWORK_AUTO
		return ConsoleAppearance(name, accent, artwork)
	}

	fun put(consoleKey: String, appearance: ConsoleAppearance)
	{
		if(consoleKey.isBlank()) return
		val editor = prefs.edit()
		val name = appearance.displayName?.trim().orEmpty()
		if(name.isEmpty()) editor.remove("$consoleKey.name") else editor.putString("$consoleKey.name", name.take(40))
		if(appearance.accentArgb == null) editor.remove("$consoleKey.accent")
		else editor.putInt("$consoleKey.accent", appearance.accentArgb or 0xFF000000.toInt())
		editor.putString("$consoleKey.artwork", appearance.artwork)
		editor.apply()
	}

	fun displayName(consoleKey: String, fallback: String): String =
		get(consoleKey).displayName ?: fallback

	companion object
	{
		const val PREFS = "firstSinConsoleAppearance"

		fun localKey(host: DisplayHost): String =
			host.registeredHost?.serverMac?.toString()?.let { "local:$it" }
				?: ("local:" + (host.id?.takeIf { it.isNotBlank() } ?: host.host))

		fun psnKey(duid: String): String = "psn:$duid"

		fun sanitizeName(raw: String): String = raw.trim().take(40)
	}
}
