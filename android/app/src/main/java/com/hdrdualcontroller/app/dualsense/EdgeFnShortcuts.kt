// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.content.Context
import android.view.KeyEvent
import com.hdrdualcontroller.app.input.MapSource

/** Fn shortcuts fire only while an Edge Fn button is held. Without Fn, the game still receives the button. */
object EdgeFnShortcuts
{
	enum class Action { NONE, OVERLAY, SESSION_REPORT, BITRATE_UP, BITRATE_DOWN, TOGGLE_OVERLAY_STATS }

	fun fnHeld(bits: Int) = bits and (MapSource.EDGE_LEFT_FN.polledBit or MapSource.EDGE_RIGHT_FN.polledBit) != 0

	fun actionFor(keyCode: Int, shortcuts: Map<String, Action>): Action? = when(keyCode)
	{
		KeyEvent.KEYCODE_BUTTON_START -> shortcuts["fn_options"]
		KeyEvent.KEYCODE_BUTTON_SELECT -> shortcuts["fn_share"]
		KeyEvent.KEYCODE_DPAD_UP -> shortcuts["fn_dpad_up"]
		KeyEvent.KEYCODE_DPAD_DOWN -> shortcuts["fn_dpad_down"]
		KeyEvent.KEYCODE_DPAD_LEFT -> shortcuts["fn_dpad_left"]
		KeyEvent.KEYCODE_DPAD_RIGHT -> shortcuts["fn_dpad_right"]
		else -> null
	}?.takeIf { it != Action.NONE }

	fun load(context: Context): Map<String, Action>
	{
		val prefs = context.getSharedPreferences("first_sin_edge_fn", Context.MODE_PRIVATE)
		fun read(key: String, fallback: Action) = runCatching { Action.valueOf(prefs.getString(key, fallback.name)!!) }.getOrDefault(fallback)
		return mapOf(
			"fn_options" to read("fn_options", Action.OVERLAY),
			"fn_share" to read("fn_share", Action.SESSION_REPORT),
			"fn_dpad_up" to read("fn_dpad_up", Action.BITRATE_UP),
			"fn_dpad_down" to read("fn_dpad_down", Action.BITRATE_DOWN),
			"fn_dpad_left" to read("fn_dpad_left", Action.TOGGLE_OVERLAY_STATS),
			"fn_dpad_right" to read("fn_dpad_right", Action.TOGGLE_OVERLAY_STATS)
		)
	}

	fun save(context: Context, key: String, action: Action)
	{
		context.getSharedPreferences("first_sin_edge_fn", Context.MODE_PRIVATE).edit().putString(key, action.name).apply()
	}
}
