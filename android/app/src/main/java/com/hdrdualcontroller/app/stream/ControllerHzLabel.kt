// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import java.util.Locale

/** Labels a measured Android active-motion rate. Never invents a value or calls it hardware polling. */
internal object ControllerHzLabel
{
	fun live(activeRateHz: Double?, connected: Boolean): String?
	{
		if(!connected || activeRateHz == null || activeRateHz <= 0.0) return null
		return String.format(Locale.US, "%.0f Hz Android active-motion, not hardware polling", activeRateHz)
	}

	fun fromDiagnostics(text: String): String?
	{
		val match = Regex("Active-motion sample rate: ([0-9]+(?:\\.[0-9]+)?)").findAll(text).lastOrNull() ?: return null
		return "${match.groupValues[1]} Hz Android active-motion, last session, not hardware polling"
	}
}
