// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import android.content.Context

/** Per-display XR layout. Values are stored under the Android display name. */
class XrDeviceProfile(context: Context, displayName: String)
{
	private val prefs = context.applicationContext.getSharedPreferences("first_sin_xr_device", Context.MODE_PRIVATE)
	private val prefix = displayName.ifBlank { "default" } + "|"

	var sizePercent: Int
		get() = prefs.getInt(prefix + "size", 80).coerceIn(50, 100)
		set(value) { prefs.edit().putInt(prefix + "size", value.coerceIn(50, 100)).apply() }
	var offsetX: Int
		get() = prefs.getInt(prefix + "x", 0).coerceIn(-20, 20)
		set(value) { prefs.edit().putInt(prefix + "x", value.coerceIn(-20, 20)).apply() }
	var offsetY: Int
		get() = prefs.getInt(prefix + "y", 0).coerceIn(-20, 20)
		set(value) { prefs.edit().putInt(prefix + "y", value.coerceIn(-20, 20)).apply() }
	var safeMarginDp: Int
		get() = prefs.getInt(prefix + "safe", 24).coerceIn(0, 64)
		set(value) { prefs.edit().putInt(prefix + "safe", value.coerceIn(0, 64)).apply() }
	var ultrawideLetterbox: Boolean
		get() = prefs.getBoolean(prefix + "ultrawide", true)
		set(value) { prefs.edit().putBoolean(prefix + "ultrawide", value).apply() }
}
