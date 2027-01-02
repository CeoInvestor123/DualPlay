// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** End-of-session numbers. Missing measurements stay null and render as n/a. */
data class SessionReportStats(
	val consoleName: String,
	val startedAtMs: Long,
	val durationMs: Long,
	val avgFps: Double?,
	val low1PctFps: Double?,
	val low01PctFps: Double?,
	val stutters: Int?,
	val framesSkipped: Int?,
	val latencyAvgMs: Double?,
	val latencyP99Ms: Double?,
	val latencyWorstMs: Double?,
	val pingMs: Double?,
	val bitrateKbps: Double?,
	val lossAvgPct: Double?,
	val lossPeakPct: Double?,
	val decodeAvgMs: Double?,
	val decodeP95Ms: Double?,
	val audioDelayMs: Double?,
	val controllerActiveHz: Double?,
	val mtuIn: Int?,
	val mtuOut: Int?,
	val bluetoothReadAvgMs: Double? = null,
	val bluetoothReadMaxMs: Double? = null,
	val lateKeyDecrypted: Int? = null,
	val lateKeyDropped: Int? = null,
	val fsrGpuAvgMs: Double? = null,
	val fsrGpuMaxMs: Double? = null,
	val fsrTimingKind: String? = null,
	val stutterTimesMs: List<Long> = emptyList(),
	val networkLossPeriods: List<String> = emptyList(),
	val timeToFirstFrameMs: Long? = null,
	val backgroundPeriods: List<String> = emptyList(),
	val wifiNote: String? = null,
	val releaseCadenceSamples: Long? = null,
    val nativeAckPeakMs: Double? = null,
    val startupRttMs: Double? = null,
    val audioOutputEstimateMs: Double? = null,
    val nativeDecodeSamples: Long? = null,
    val requestedBitrateKbps: Int? = null,
    val bitrateMode: String? = null,
    val startupLow1PctFps: Double? = null,
    val startupCadenceSamples: Long? = null
)
{
	fun gradeFps(value: Double?, target: Double = 60.0) = when
	{
		value == null -> Grade.NA
		value >= target * 0.95 -> Grade.GOOD
		value >= target * 0.80 -> Grade.FAIR
		else -> Grade.POOR
	}

	fun gradeLower(value: Double?, good: Double, fair: Double) = when
	{
		value == null -> Grade.NA
		value <= good -> Grade.GOOD
		value <= fair -> Grade.FAIR
		else -> Grade.POOR
	}

	enum class Grade { GOOD, FAIR, POOR, NA }

	companion object
	{
		fun elapsedDurationMs(rows: List<String>): Long? =
            rows.mapNotNull { it.substringBefore(',').toLongOrNull()?.takeIf { n -> n >= 0 } }.maxOrNull()

        fun startedAtFromLogName(name: String): Long? {
            val stamp = Regex("""^chiaki_session_(\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}-\d{3})\.log$""")
                .matchEntire(name)?.groupValues?.get(1) ?: return null
            return runCatching {
                java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss-SSS", java.util.Locale.US).apply {
                    isLenient = false
                }.parse(stamp)?.time
            }.getOrNull()
        }

        fun wifiFrequencyMhz(logText: String): Int?
		{
			val logged = Regex("freq=(\\d+)").findAll(logText).mapNotNull { it.groupValues[1].toIntOrNull() }.filter { it > 0 }.lastOrNull()
			return logged
		}

		fun dfsChannelNote(freqMhz: Int?): String?
		{
			val freq = freqMhz ?: return null
			val dfs = freq in 5260..5320 || freq in 5500..5720
			return if(dfs) "Wi-Fi was on DFS channel $freq MHz; radar detection can stall the radio." else null
		}

		fun bluetoothLatency(logText: String): Pair<Double?, Double?>
		{
			val match = Regex("input report read latency over Bluetooth: avg (\\d+(?:\\.\\d+)?) ms, max (\\d+(?:\\.\\d+)?) ms").find(logText) ?: return null to null
			return match.groupValues[1].toDouble() to match.groupValues[2].toDouble()
		}

		// CSV telemetry is decimal numeric data. Avoid the per-cell Kotlin regex
		// validation that dominated the session-report ANR, and reject non-finite values.
		private fun csvNumber(value: String?): Double? {
			if(value.isNullOrEmpty()) return null
			return try { java.lang.Double.parseDouble(value).takeIf { it.isFinite() } }
			catch(_: NumberFormatException) { null }
		}

		fun fromCsv(consoleName: String, startedAtMs: Long, durationMs: Long, rows: List<String>, mtuIn: Int?, mtuOut: Int?, logText: String = ""): SessionReportStats
		{
			val parsed = rows.mapNotNull { row ->
				val f = row.split(',')
				if(f.size < 10) null else f
			}
			fun nums(index: Int) = parsed.mapNotNull { csvNumber(it.getOrNull(index)) }
			fun background(fields: List<String>) = fields.getOrNull(29) == "1"
			val foreground = parsed.filterNot { background(it) }
			val firstFrameMs = foreground.firstOrNull { (csvNumber(it.getOrNull(4)) ?: 0.0) > 0.0 || (csvNumber(it.getOrNull(5)) ?: 0.0) > 0.0 }
				?.getOrNull(0)?.toLongOrNull()
			val gameplay = (if(firstFrameMs == null) foreground else foreground.filter { (it.getOrNull(0)?.toLongOrNull() ?: 0L) >= firstFrameMs })
			val fps = gameplay.mapNotNull { csvNumber(it.getOrNull(4)) }
			val backgroundPeriods = ArrayList<String>()
			var bgStart: Long? = null
			var bgEnd: Long? = null
			fun clock(elapsed: Long) = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(startedAtMs + elapsed))
			fun closeBackground() {
				val start = bgStart
				val end = bgEnd
				if(start != null && end != null)
					backgroundPeriods += "App in background ${clock(start)}-${clock(end)}, not counted"
				bgStart = null
				bgEnd = null
			}
			for(fields in parsed) {
				val elapsed = fields.getOrNull(0)?.toLongOrNull() ?: continue
				if(background(fields)) {
					if(bgStart == null) bgStart = elapsed
					bgEnd = elapsed
				} else closeBackground()
			}
			closeBackground()
			val counted = foreground.ifEmpty { parsed }
			val sortedFps = fps.sorted()
			fun percentileLow(p: Double): Double? {
				if(sortedFps.isEmpty()) return null
				val idx = ((sortedFps.size - 1) * p).toInt().coerceIn(0, sortedFps.lastIndex)
				return sortedFps[idx]
			}
			// Session-wide release-gap histogram, not percentiles of per-second decode FPS.
            // Older logs retain their explicitly labeled CSV estimate.
            val cadence = Regex("""Pacing: session release cadence samples=(\d+) low1_millifps=(\d+) low01_millifps=(\d+)""")
                .findAll(logText).lastOrNull()
            val startupCadence = Regex("""Pacing: startup release cadence samples=(\d+) low1_millifps=(\d+)""").findAll(logText).lastOrNull()
            val startupCount = startupCadence?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
            val startupLow = startupCadence?.groupValues?.get(2)?.toLongOrNull()?.takeIf { it > 0 }?.div(1000.0)
            val cadenceCount = cadence?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
            fun releaseLow(index: Int, minimum: Long, legacy: Double): Double? =
                if(cadenceCount == null) { if(logText.contains("Pacing: steady release cadence unavailable")) null else percentileLow(legacy) }
                else if(cadenceCount < minimum) null
                else cadence?.groupValues?.get(index)?.toLongOrNull()?.takeIf { it > 0 }?.div(1000.0)
            val rtt = nums(3).filter { it.isFinite() && it > 0.0 }
            fun loggedMs(label: String): List<Double> =
                Regex(Regex.escape(label) + """([0-9]+(?:\.[0-9]+)?) ms""").findAll(logText)
                    .mapNotNull { it.groupValues[1].toDoubleOrNull()?.takeIf { n -> n.isFinite() && n > 0.0 } }.toList()
            val nativePeak = loggedMs("session max ACK RTT=").maxOrNull()
            val startupRtt = loggedMs("startup RTT=").firstOrNull()
            // Native windows contain disjoint decoded-frame counts. Do not
            // reweight a one-frame startup measurement once per CSV row.
            data class DecodeWindow(val avg: Double, val p95: Double, val frames: Long)
            val nativeDecode = Regex("""Latency: decode \(input queued -> output (?:released|dequeued)\): avg ([0-9.]+) ms, p95 ([0-9.]+) ms, max [0-9.]+ ms over (\d+) frames""")
                .findAll(logText).mapNotNull { match ->
                    val avg = csvNumber(match.groupValues[1]) ?: return@mapNotNull null
                    val p95 = csvNumber(match.groupValues[2]) ?: return@mapNotNull null
                    val frames = match.groupValues[3].toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                    DecodeWindow(avg, p95, frames)
                }.toList()
            val nativeDecodeSamples = nativeDecode.sumOf { it.frames }.takeIf { it > 0 }
            val nativeDecodeAvg = nativeDecodeSamples?.let { count -> nativeDecode.sumOf { it.avg * it.frames } / count }
            // A true session percentile cannot be reconstructed from window
            // percentiles. Show worst p95 among windows with >=60 frames.
            val nativeSteadyP95 = nativeDecode.filter { it.frames >= 60 }.maxOfOrNull { it.p95 }
            val audioOutput = Regex("""Audio output presentation estimate: ([0-9.]+) ms""")
                .findAll(logText).mapNotNull { csvNumber(it.groupValues[1])?.takeIf { n -> n in 0.0..1000.0 } }
                .toList().takeIf { it.isNotEmpty() }?.average()

			val loss = nums(2)
			val stutterGaps = counted.mapNotNull { fields ->
				val gap = csvNumber(fields.getOrNull(9))
				val elapsed = fields.getOrNull(0)?.toLongOrNull()
				if(gap != null && gap > 50.0 && elapsed != null) elapsed else null
			}
			val lossPeriods = ArrayList<String>()
			var lossStart: Long? = null
			var lossEnd: Long? = null
			fun closeLoss() {
				val start = lossStart
				val end = lossEnd
				if(start != null && end != null)
					lossPeriods += "network loss ${start}-${end} ms"
				lossStart = null
				lossEnd = null
			}
			for(fields in counted) {
				val elapsed = fields.getOrNull(0)?.toLongOrNull() ?: continue
				val pct = csvNumber(fields.getOrNull(2)) ?: 0.0
				if(pct >= 3.0) {
					if(lossStart == null) lossStart = elapsed
					lossEnd = elapsed
				} else closeLoss()
			}
			closeLoss()
			val keyWindow = Regex("late packets decrypted / dropped by key window: (\\d+) / (\\d+)").findAll(logText).lastOrNull()
			val fsrGpu = Regex("FSR GPU time avg ([0-9.]+) ms, max ([0-9.]+) ms").findAll(logText).lastOrNull()
			val fsrWall = Regex("FSR pass wall avg ([0-9.]+) ms, max ([0-9.]+) ms").findAll(logText).lastOrNull()
			val fsrTiming = fsrGpu ?: fsrWall
			val bluetooth = bluetoothLatency(logText)
            val launch = Regex("""Bitrate: (Auto chose|Auto-tune|manual setting) (\d+) kbps""").findAll(logText).lastOrNull()
            val request = Regex("""Bitrate: session summary: \d+ s, requested (\d+) kbps""").findAll(logText).lastOrNull()?.groupValues?.get(1)?.toIntOrNull()
                ?: launch?.groupValues?.get(2)?.toIntOrNull()
			return SessionReportStats(
				consoleName = consoleName,
				startedAtMs = startedAtMs,
				durationMs = elapsedDurationMs(rows) ?: durationMs,
				avgFps = fps.takeIf { it.isNotEmpty() }?.average(),
				low1PctFps = releaseLow(2, 100, 0.01),
				low01PctFps = releaseLow(3, 1000, 0.001),
				stutters = counted.lastOrNull()?.getOrNull(15)?.toIntOrNull() ?: stutterGaps.size.takeIf { counted.isNotEmpty() },
				framesSkipped = counted.lastOrNull()?.getOrNull(11)?.toIntOrNull(),
				latencyAvgMs = rtt.takeIf { it.isNotEmpty() }?.average(),
				latencyP99Ms = rtt.sorted().let { if(it.isEmpty()) null else it[((it.size - 1) * 0.99).toInt()] },
				latencyWorstMs = rtt.maxOrNull(),
				pingMs = rtt.takeIf { it.isNotEmpty() }?.average(),
				bitrateKbps = nums(1).takeIf { it.isNotEmpty() }?.average(),
				lossAvgPct = loss.takeIf { it.isNotEmpty() }?.average(),
				lossPeakPct = loss.maxOrNull(),
				decodeAvgMs = nativeDecodeAvg ?: nums(6).takeIf { it.isNotEmpty() }?.average(),
				decodeP95Ms = if(nativeDecodeSamples != null) nativeSteadyP95 else nums(7).maxOrNull(),
				audioDelayMs = nums(18).takeIf { it.isNotEmpty() }?.average(),
				controllerActiveHz = nums(23).filter { it >= 100.0 }.takeIf { it.isNotEmpty() }?.average(),
				mtuIn = mtuIn,
				mtuOut = mtuOut,
				bluetoothReadAvgMs = bluetooth.first,
				bluetoothReadMaxMs = bluetooth.second,
				lateKeyDecrypted = keyWindow?.groupValues?.get(1)?.toIntOrNull(),
				lateKeyDropped = keyWindow?.groupValues?.get(2)?.toIntOrNull(),
				fsrGpuAvgMs = fsrTiming?.groupValues?.get(1)?.toDoubleOrNull(),
				fsrGpuMaxMs = fsrTiming?.groupValues?.get(2)?.toDoubleOrNull(),
				fsrTimingKind = when {
					fsrGpu != null -> "GPU"
					fsrWall != null -> "pass wall"
					else -> null
				},
				stutterTimesMs = stutterGaps,
				networkLossPeriods = lossPeriods,
				timeToFirstFrameMs = firstFrameMs,
				backgroundPeriods = backgroundPeriods,
				wifiNote = dfsChannelNote(wifiFrequencyMhz(logText)),
                releaseCadenceSamples = cadenceCount,
                nativeAckPeakMs = nativePeak, startupRttMs = startupRtt,
                audioOutputEstimateMs = audioOutput, nativeDecodeSamples = nativeDecodeSamples,
                requestedBitrateKbps = request, bitrateMode = launch?.groupValues?.get(1),
                startupLow1PctFps = startupLow, startupCadenceSamples = startupCount
			)
		}
	}
}
