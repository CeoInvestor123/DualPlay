// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.content.Context

/**
 * First Sin mapping slots for a DualSense Edge. Hardware stick curves, trigger stops,
 * and the controller's own profile index are used only when a HID report actually contains them.
 * The public input reports 0x01 and 0x31 do not expose those fields, so they stay unavailable.
 */
class EdgeProfileStore(context: Context)
{
	private val prefs = context.applicationContext.getSharedPreferences("first_sin_edge_profiles", Context.MODE_PRIVATE)

	fun activeSlot(): Int = prefs.getInt("slot", 1).coerceIn(1, 3)
	fun setSlot(slot: Int) { prefs.edit().putInt("slot", slot.coerceIn(1, 3)).apply() }

	fun mapping(slot: Int = activeSlot()): String = prefs.getString("map_$slot", "") ?: ""
	fun saveMapping(slot: Int, encoded: String) { prefs.edit().putString("map_$slot", encoded).apply() }
	fun resetMapping(slot: Int) { prefs.edit().remove("map_${slot.coerceIn(1, 3)}").apply() }

	fun hardwareProfileLabel(report: ByteArray?): String
	{
		// Input reports do not carry the Edge profile index, stick curve, or trigger-stop state.
		return if(report == null) "Hardware Edge profile: unavailable (no HID report)"
		else "Hardware Edge profile: unavailable in input report 0x" + Integer.toHexString(report[0].toInt() and 0xFF)
	}
}
