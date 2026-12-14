// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import java.util.Locale
import kotlin.math.roundToInt

/**
 * NIXANI v36: "Stream performance overlay" stats for the in-stream STATUS overlay. Pure Kotlin (formatting only), unit tested.
 * Values that are not known yet are passed as null and shown as [unknown].
 */
data class PerfStats(
	val reqWidth: Int,
	val reqHeight: Int,
	val reqFps: Int,
	/** resolution of the stream being received (adaptive stream profile) */
	val streamWidth: Int?,
	val streamHeight: Int?,
	/** picture size reported by the decoder */
	val decodedWidth: Int?,
	val decodedHeight: Int?,
	val decodedFps: Double?,
	val receivedFps: Double?,
	/** measured received video bitrate */
	val bitrateKbps: Double?,
	val requestedKbps: Int,
	val bitrateAuto: Boolean,
	/** senkusha round trip time */
	val rttMs: Double?,
	val lossPercent: Double?,
	val fecRecovered: Long?,
	val fecFailed: Long?,
	val framesLost: Long?,
	val decodeAvgMs: Double?,
	val decodeP95Ms: Double?,
	val displayHz: Double?,
	val audioBufferMs: Double?,
)

/** Localized templates, filled by the activity from string resources. */
data class PerfLabels(
	val unknown: String,
	val auto: String,
	val resolution: String,   // "Resolution: %1$s requested, %2$s received, %3$s decoded"
	val fps: String,          // "FPS: %1$s requested, %2$s decoded, %3$s received"
	val bitrate: String,      // "Bitrate: %1$s Mbps received, %2$s kbps requested%3$s"
	val rtt: String,          // "RTT: %1$s ms (senkusha)"
	val loss: String,         // "Packet loss: %1$s%%, FEC recovered %2$s, FEC failed %3$s, lost frames %4$s"
	val decode: String,       // "Decode time: avg %1$s ms, p95 %2$s ms"
	val display: String,      // "Display: %1$s Hz, audio buffer %2$s ms"
)

object StatusPerformance
{
	private fun n1(v: Double?) = v?.let { String.format(Locale.US, "%.1f", it) }
	private fun n0(v: Double?) = v?.roundToInt()?.toString()

	private fun res(w: Int?, h: Int?, unknown: String) = if(w != null && h != null && w > 0 && h > 0) w.toString() + "x" + h else unknown

	/** The one-line Small size: "1080p60 · 18.4 Mbps · 32 ms · 0.1% · 7 ms" (resolution and fps, bitrate, RTT, packet loss, decode time). */
	fun compactLine(s: PerfStats, unknown: String): String
	{
		val h = s.streamHeight ?: s.decodedHeight ?: s.reqHeight
		val fps = s.decodedFps?.roundToInt() ?: s.reqFps
		val mbps = s.bitrateKbps?.let { String.format(Locale.US, "%.1f", it / 1000.0) } ?: unknown
		val rtt = s.rttMs?.let { if(it < 10) String.format(Locale.US, "%.1f", it) else n0(it) } ?: unknown
		val loss = n1(s.lossPercent) ?: unknown
		val dec = n1(s.decodeAvgMs) ?: unknown
		return h.toString() + "p" + fps + " · " + mbps + " Mbps · " + rtt + " ms · " + loss + "% · " + dec + " ms"
	}

	/** Medium: resolution, fps, bitrate, RTT, packet loss, decode time. */
	fun mediumLines(s: PerfStats, l: PerfLabels): List<String>
	{
		val u = l.unknown
		return listOf(
			String.format(Locale.US, l.resolution, res(s.reqWidth, s.reqHeight, u), res(s.streamWidth, s.streamHeight, u), res(s.decodedWidth, s.decodedHeight, u)),
			String.format(Locale.US, l.fps, s.reqFps.toString(), n1(s.decodedFps) ?: u, n1(s.receivedFps) ?: u),
			String.format(Locale.US, l.bitrate, s.bitrateKbps?.let { String.format(Locale.US, "%.2f", it / 1000.0) } ?: u, s.requestedKbps.toString(), if(s.bitrateAuto) " (" + l.auto + ")" else ""),
			String.format(Locale.US, l.rtt, s.rttMs?.let { if(it < 10) String.format(Locale.US, "%.1f", it) else n0(it) } ?: u),
			String.format(Locale.US, l.loss, n1(s.lossPercent) ?: u, s.fecRecovered?.toString() ?: u, s.fecFailed?.toString() ?: u, s.framesLost?.toString() ?: u),
			String.format(Locale.US, l.decode, n1(s.decodeAvgMs) ?: u, n1(s.decodeP95Ms) ?: u),
		)
	}

	/** Large: Medium plus display refresh rate and audio buffer. */
	fun largeLines(s: PerfStats, l: PerfLabels): List<String> =
		mediumLines(s, l) + String.format(Locale.US, l.display, n1(s.displayHz) ?: l.unknown, n1(s.audioBufferMs) ?: l.unknown)
}
