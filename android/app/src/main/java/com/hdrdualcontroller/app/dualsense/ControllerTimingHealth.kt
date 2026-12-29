// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

/**
 * Grades Android sample timing only while the pad is in active motion.
 * Idle gaps are labeled Idle, never Poor/Irregular. Software rates are not hardware polling.
 */
internal object ControllerTimingHealth
{
	fun label(
		connected: Boolean,
		snapshot: ControllerTimingWindow.Snapshot,
		nowNs: Long,
		lastSampleNs: Long?
	): String
	{
		if(!connected) return "Unavailable"
		if(lastSampleNs == null || nowNs - lastSampleNs > (ControllerTimingWindow.IDLE_GAP_MS * 1_000_000L).toLong())
			return "Idle"
		val rate = snapshot.activeRateHz ?: return if(snapshot.samples < 8) "Idle" else "Insufficient samples"
		val jitter = snapshot.activeJitterMs ?: return "Idle"
		val gap = snapshot.activeMaxIntervalMs ?: return "Idle"
		if(snapshot.samples < 30) return "Insufficient samples"
		val meanMs = 1000.0 / rate
		return when
		{
			jitter / meanMs > 0.75 || gap / meanMs > 8.0 -> "Irregular"
			jitter / meanMs > 0.25 || gap / meanMs > 3.0 -> "Variable"
			else -> "Consistent"
		}
	}
}
