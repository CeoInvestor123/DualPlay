// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import android.content.Context

/** Remembers a stream mode per game. Games without their own entry use the default mode. */
internal class GamePresetStore(context: Context)
{
	private val prefs = context.applicationContext.getSharedPreferences("game_stream_modes", Context.MODE_PRIVATE)

	val hasDefault: Boolean get() = prefs.contains("default")

	var defaultPreset: StreamModePreset
		get() = StreamModePreset.fromId(prefs.getString("default", StreamModePreset.BALANCED.id)) ?: StreamModePreset.BALANCED
		set(value) { prefs.edit().putString("default", value.id).apply() }

	fun presetFor(gameKey: String): StreamModePreset? =
		StreamModePreset.fromId(prefs.getString("game:$gameKey", null))

	fun remember(gameKey: String, preset: StreamModePreset?)
	{
		prefs.edit().apply {
			if(preset == null) remove("game:$gameKey") else putString("game:$gameKey", preset.id)
		}.apply()
	}

	/** Game preset, else an explicitly chosen default. Null leaves the current stream settings unchanged. */
	fun presetForLaunch(gameKey: String?): StreamModePreset? =
		gameKey?.let { presetFor(it) } ?: if(hasDefault) defaultPreset else null

	fun applyForLaunch(context: Context, gameKey: String?)
	{
		presetForLaunch(gameKey)?.let { StreamModePresets.apply(context, it) }
	}
}

internal object PendingGameLaunch
{
	var key: String? = null
}
