// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/**
 * MINI overlay is a single left-to-right telemetry strip. Only live measured
 * fields are included; missing values are omitted rather than filled with placeholders.
 */
internal object MiniOverlayFormat {
	const val UNKNOWN = "--"
	const val SEPARATOR = " | "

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

	fun measured(value: String?): String? =
		value?.trim()?.takeIf { it.isNotEmpty() && it != UNKNOWN && !it.equals("Unknown", true) && it != "null" }

	fun resolutionLabel(width: Int?, height: Int?): String? {
		val w = width?.takeIf { it > 0 } ?: return null
		val h = height?.takeIf { it > 0 } ?: return null
		return if(h == 1080 || h == 720 || h == 2160) "${h}p" else "${w}x$h"
	}

	fun hdrCodecLabel(output: Long?): String = when(output) {
        2L -> "HEVC+HDR"
        1L -> "HEVC HDR unconfirmed"
        else -> "HEVC HDR requested"
    }

    fun liveDecodeMs(avgUs: Long?, samples: Long?, fps: Double?): Double? =
        avgUs?.takeIf { it > 0 && (samples ?: 0L) >= 5L && (fps ?: 0.0) > 0.0 }?.div(1000.0)

    fun pipelineLabel(resolution: String?, codec: String?, fsr: Boolean, gles: Boolean): String? {
		val res = measured(resolution)
		val tags = buildList {
			if(gles) add("GLES")
			if(fsr) add("FSR")
			measured(codec)?.let { add(it) }
		}
		return when {
			res != null && tags.isNotEmpty() -> "$res (${tags.joinToString(", ")})"
			res != null -> res
			tags.isNotEmpty() -> tags.joinToString(", ")
			else -> null
		}
	}

	fun bar(
		pipeline: String?,
		rttMs: String?,
		bitrateMbps: String?,
		lossPercent: String?,
		fps: String?,
		battery: String?,
		network: String?,
		decodeMs: String? = null
	): String {
		val parts = buildList {
			measured(pipeline)?.let { add(it) }
			measured(rttMs)?.let { add("RTT $it ms") }
			measured(bitrateMbps)?.let { add("BT $it Mbps") }
			measured(lossPercent)?.let { add("Loss $it%") }
			measured(decodeMs)?.let { add("DT $it ms") }
			measured(fps)?.let { add("$it FPS") }
			measured(battery)?.takeIf { it != UNKNOWN }?.let { add("Battery $it") }
			measured(network)?.takeIf { it != UNKNOWN }?.let { add(it) }
		}
		return parts.joinToString(SEPARATOR)
	}

	/** Shorter labels without changing values or creating new telemetry. */
	fun compactBar(bar: String): String = bar.split(SEPARATOR).map { field ->
		when {
			field.startsWith("Battery ") -> field.replaceFirst("Battery ", "Pad ")
			field.startsWith("Network ") -> field.removePrefix("Network ")
			field.startsWith("Received ") -> field.replaceFirst("Received ", "BT ")
			else -> field
		}
	}.filter { it.isNotBlank() && !it.contains(UNKNOWN) }.joinToString(" · ")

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

	fun intactBar(bar: String): Boolean {
		if(bar.isBlank() || bar.contains('\n')) return false
		if(bar.startsWith(SEPARATOR) || bar.endsWith(SEPARATOR) || bar.contains("$SEPARATOR$SEPARATOR")) return false
		return bar.split(SEPARATOR).all { it.isNotBlank() && it != UNKNOWN }
	}
}
