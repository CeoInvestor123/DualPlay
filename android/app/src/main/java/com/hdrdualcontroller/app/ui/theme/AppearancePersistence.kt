// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.theme

/** JVM-testable encode/decode for appearance preferences. */
internal object AppearancePersistence
{
	fun encode(settings: AppearanceSettings): Map<String, String>
	{
		val out = linkedMapOf(
			"preset" to settings.preset.id,
			"mode" to settings.mode.id
		)
		settings.custom.forEach { (role, color) -> out[role.id] = color.toString() }
		return out
	}

	fun decode(values: Map<String, String?>): AppearanceSettings
	{
		val custom = ColorRole.values().mapNotNull { role ->
			values[role.id]?.toIntOrNull()?.let { role to it }
		}.toMap()
		return AppearanceSettings(
			preset = ThemePreset.fromId(values["preset"]),
			mode = DisplayMode.fromId(values["mode"]),
			custom = custom
		)
	}
}
