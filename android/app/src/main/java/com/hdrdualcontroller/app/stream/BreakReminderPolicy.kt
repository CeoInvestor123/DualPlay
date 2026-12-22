// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Optional play-break reminder. Never ends a live session. */
internal object BreakReminderPolicy
{
	const val DEFAULT_INTERVAL_MINUTES = 60
	const val SUGGESTED_BREAK_MINUTES = 10
	const val PREF_ENABLED = "breaks"
	const val PREF_INTERVAL = "break_interval_min"

	fun intervalMinutes(stored: Int): Int = stored.takeIf { it in listOf(30, 45, 60, 90, 120) } ?: DEFAULT_INTERVAL_MINUTES

	fun shouldRemind(enabled: Boolean, activeMinutes: Int, intervalMinutes: Int): Boolean =
		enabled && activeMinutes >= intervalMinutes(intervalMinutes)

	fun message(breakMinutes: Int = SUGGESTED_BREAK_MINUTES): String =
		"Time for a $breakMinutes-minute break. The stream keeps running."
}
