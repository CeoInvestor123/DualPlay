// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import kotlin.math.roundToInt

/** Suggests the next session bitrate from measured live samples only. */
internal object AutoTune
{
	data class Sample(val bitrateKbps: Double?, val lossPercent: Double?, val rttMs: Double?)
	data class Result(val suggestedKbps: Int?, val message: String)

	fun suggest(samples: List<Sample>, requestedKbps: Int, capKbps: Int, elapsedMs: Long): Result
	{
		if(elapsedMs < 10_000L)
			return Result(null, "Auto-tune needs about 10 seconds of live measurement.")
		val measured = samples.mapNotNull { it.bitrateKbps }.filter { it > 0.0 }
		if(measured.size < 5)
			return Result(null, "Auto-tune did not receive enough live bitrate samples.")
		val avg = measured.average()
		val loss = samples.mapNotNull { it.lossPercent }.average().takeIf { samples.any { it.lossPercent != null } }
		val rtt = samples.mapNotNull { it.rttMs }.average().takeIf { samples.any { it.rttMs != null } }
		var suggested = avg.roundToInt().coerceIn(2000, capKbps)
		if(loss != null && loss >= 2.0) suggested = (suggested * 0.85).roundToInt().coerceAtLeast(2000)
		if(rtt != null && rtt >= 40.0) suggested = (suggested * 0.9).roundToInt().coerceAtLeast(2000)
		suggested = ((suggested + 250) / 500) * 500
		suggested = suggested.coerceIn(2000, capKbps)
		val lossText = loss?.let { String.format(java.util.Locale.US, "%.1f", it) + "%" } ?: "loss not measured"
		val rttText = rtt?.let { String.format(java.util.Locale.US, "%.0f", it) + " ms" } ?: "RTT not measured"
		return Result(
			suggested,
			"Measured ${avg.roundToInt()} kbps over ${elapsedMs / 1000}s, $lossText, $rttText. Suggested $suggested kbps for the next session. The current stream keeps $requestedKbps kbps."
		)
	}
}
