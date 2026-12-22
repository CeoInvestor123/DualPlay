// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.theme

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Permanent appearance preferences. Independent of PSN tokens and console registrations. */
class AppearanceStore(context: Context)
{
	private val prefs: SharedPreferences =
		context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

	private val _state = MutableStateFlow(read(prefs))
	val state: StateFlow<AppearanceSettings> = _state.asStateFlow()

	fun current(): AppearanceSettings = _state.value

	fun apply(settings: AppearanceSettings)
	{
		write(prefs, settings)
		_state.value = settings
		synchronized(lock) { shared = this }
	}

	fun reset() = apply(AppearanceSettings.DEFAULT)

	companion object
	{
		const val PREFS = "firstSinAppearance"
		private val lock = Any()
		@Volatile private var shared: AppearanceStore? = null

		fun get(context: Context): AppearanceStore
		{
			shared?.let { return it }
			return synchronized(lock) {
				shared ?: AppearanceStore(context.applicationContext).also { shared = it }
			}
		}

		internal fun read(prefs: SharedPreferences): AppearanceSettings
		{
			val custom = ColorRole.values().mapNotNull { role ->
				if(!prefs.contains(role.id)) null
				else role to prefs.getInt(role.id, 0)
			}.toMap()
			return AppearanceSettings(
				preset = ThemePreset.fromId(prefs.getString("preset", ThemePreset.BLACK_PURPLE.id)),
				mode = DisplayMode.fromId(prefs.getString("mode", DisplayMode.DARK.id)),
				custom = custom
			)
		}

		internal fun write(prefs: SharedPreferences, settings: AppearanceSettings)
		{
			val editor = prefs.edit()
				.putString("preset", settings.preset.id)
				.putString("mode", settings.mode.id)
			ColorRole.values().forEach { role ->
				val value = settings.custom[role]
				if(value == null) editor.remove(role.id) else editor.putInt(role.id, value)
			}
			editor.apply()
		}
	}
}
