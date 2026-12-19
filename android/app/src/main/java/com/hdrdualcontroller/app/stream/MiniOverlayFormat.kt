// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/**
 * MINI overlay labels stay complete. Layout must wrap rather than clip, and a
 * connected controller keeps the last real battery / network reading.
 */
internal object MiniOverlayFormat {
	const val UNKNOWN = "--"

	fun fps(value: String) = "FPS $value"
	fun bitrate(value: String) = "Received $value Mbps"
	fun rtt(value: String) = "RTT $value ms"
	fun loss(value: String) = "Loss $value%"
	fun battery(value: String) = "Battery $value"
	fun network(value: String) = "Network $value"

	fun batteryValue(connected: Boolean, percent: Int?, lastKnownPercent: Int?): String {
		val live = percent?.takeIf { connected && it in 0..100 }
		val held = lastKnownPercent?.takeIf { connected && it in 0..100 }
		return (live ?: held)?.let { "$it%" } ?: UNKNOWN
	}

	fun networkValue(label: String?, lastKnownLabel: String?): String {
		val live = label?.trim()?.takeIf { it.isNotEmpty() && it != UNKNOWN && !it.equals("Unknown", true) }
		val held = lastKnownLabel?.trim()?.takeIf { it.isNotEmpty() && it != UNKNOWN && !it.equals("Unknown", true) }
		return live ?: held ?: UNKNOWN
	}

	fun lines(
		fps: String,
		bitrate: String,
		rtt: String,
		loss: String,
		battery: String,
		network: String
	): List<String> = listOf(fps(fps), bitrate(bitrate), rtt(rtt), loss(loss), battery(battery), network(network))

	/** Every MINI line keeps its full label; truncation is a layout bug, not a format. */
	fun intact(line: String): Boolean = when {
		line.startsWith("FPS ") -> line.length > 4
		line.startsWith("Received ") && line.endsWith(" Mbps") -> true
		line.startsWith("RTT ") && line.endsWith(" ms") -> true
		line.startsWith("Loss ") && line.endsWith("%") -> true
		line.startsWith("Battery ") -> line.removePrefix("Battery ").let { it == UNKNOWN || it.endsWith("%") }
		line.startsWith("Network ") -> line.length > 8
		else -> false
	}
}
