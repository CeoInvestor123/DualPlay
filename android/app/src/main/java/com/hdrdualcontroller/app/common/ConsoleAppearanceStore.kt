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

    // Hardware model is presentation-only, device-local and intentionally separate
    // from the synced name/artwork and from Remote Play registration/target.
    fun ps4ModelOverride(consoleKey: String): Ps4HardwareModel =
        Ps4HardwareModel.fromValue(prefs.getString("$consoleKey.ps4ModelOverride", null))

    fun detectedPs4Model(consoleKey: String): Ps4HardwareModel =
        Ps4HardwareModel.fromValue(prefs.getString("$consoleKey.ps4ModelDetected", null))

    fun putPs4ModelOverride(consoleKey: String, model: Ps4HardwareModel) {
        if(consoleKey.isBlank()) return
        val editor = prefs.edit()
        if(model == Ps4HardwareModel.UNKNOWN) editor.remove("$consoleKey.ps4ModelOverride")
        else editor.putString("$consoleKey.ps4ModelOverride", model.value)
        editor.apply()
    }

    fun rememberDetectedPs4Model(consoleKey: String, model: Ps4HardwareModel) {
        if(consoleKey.isBlank() || model == Ps4HardwareModel.UNKNOWN || detectedPs4Model(consoleKey) == model) return
        prefs.edit().putString("$consoleKey.ps4ModelDetected", model.value).apply()
    }

    fun hardwareLabel(consoleKey: String, ps5: Boolean, hostType: String? = null): String =
        Ps4HardwareModel.label(ps5, ps4ModelOverride(consoleKey),
            Ps4HardwareModel.fromReportedType(hostType), detectedPs4Model(consoleKey))

	fun displayName(consoleKey: String, fallback: String): String {
        val remembered = prefs.getString("$consoleKey.discoveredNickname", null)
        val observed = com.hdrdualcontroller.app.ui.main.ConsoleDisplayName.prefer(fallback, remembered)
        return com.hdrdualcontroller.app.ui.main.ConsoleDisplayName.prefer(get(consoleKey).displayName, observed)
    }

    fun rememberDiscoveredNickname(consoleKey: String, name: String?) {
        if(!com.hdrdualcontroller.app.ui.main.ConsoleDisplayName.isReal(name) ||
            !consoleKey.startsWith("local:") || prefs.getString("$consoleKey.discoveredNickname", null) == name) return
        prefs.edit().putString("$consoleKey.discoveredNickname", name).apply()
    }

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
