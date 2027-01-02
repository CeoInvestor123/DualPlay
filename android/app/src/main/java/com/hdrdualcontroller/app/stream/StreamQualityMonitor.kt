package com.hdrdualcontroller.app.stream

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * NIXANI: samples the native stream counters every second while a session is connected, logs "Bitrate:" lines (measured vs requested,
 * loss, lost frames) and, when the session ends, stores the result for the next Auto bitrate decision.
 */
class StreamQualityMonitor(
	private val context: Context,
	private val requestedKbps: Int,
	private val classKey: String?,
	private val away: Boolean,
	private val log: (String) -> Unit,
	private val launchLink: BitrateAuto.Link? = BitrateAuto.currentLaunchLink,
	private val statsProvider: () -> LongArray?,
	private val backgrounded: () -> Boolean = { false },
    private val linkSnapshot: (BitrateAuto.Link?) -> Unit = {},
    private val thermalSnapshot: () -> ThermalSnapshot = { ThermalSnapshot() },
    private val reduceOptionalProcessing: () -> Unit = {}
)
{
	private val handler = Handler(Looper.getMainLooper())
	private val acc = SessionQualityAccumulator(requestedKbps, SystemClock.elapsedRealtime())
	private var prev: StreamStatsSample? = null
	private var running = false
	private var finished = false
	private var ticks = 0
	private var lastExtra = ""
	private var minConsoleTarget = 0
	private var fecFailedLast = 0L
	private val awayType = launchLink?.family
	private val consoleScope = BitrateAuto.scopeFromClassKey(classKey)
	private var previousLink = launchLink
	private var segment: SessionQualityAccumulator? = null
	private var segmentFecStart = 0L
	private var segmentFecLast = 0L
	private var networkChanged = false
	private var handoverSamples = 0
	private val handover = HandoverWindow()
	private val livePath = LivePathEstimate(requestedKbps, away)
	private var previousFec: Long? = null
	private var lastFecPenaltyMs = -10000L
	private var recoverySkipped = 0L
	private var decoderRejected = 0L
	private var renderDropped = 0L
    private var awayVideoReorder = 0L
    private var awayAudioReorder = 0L
	private var cleanSegmentSamples = 0
	private var previousConsoleTarget = 0L
	private val ackGate = AckSampleGate()
    private var reportAckCount = 0
    private var reportAckPeak: Double? = null
    private val reportRecentAck = java.util.ArrayDeque<Double>()
    private fun recentReportMedian(): Double? {
        val sorted = reportRecentAck.sorted()
        return if(sorted.isEmpty()) null else (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2.0
    }
	private fun recentAckDetails(): String {
        val sorted = reportRecentAck.sorted()
        if(sorted.isEmpty()) return ", recent sampled ACK min/p90=unavailable"
        val p90 = sorted[(kotlin.math.ceil(sorted.size * 0.9).toInt() - 1).coerceIn(0, sorted.lastIndex)]
        val median = recentReportMedian()!!
        return String.format(java.util.Locale.US, ", recent sampled ACK min=%.1f ms, p90=%.1f ms, median rounded=%d ms, truncated=%d ms (comparison only; PXPlay method unknown)", sorted.first(), p90, kotlin.math.round(median).toInt(), median.toInt())
    }
    private val diagnosticAckWindow = java.util.ArrayDeque<Double>()
	private val csvStartMs = SystemClock.elapsedRealtime()
    private val configuredFeedbackInterval = com.hdrdualcontroller.app.common.Preferences(context).localFeedbackIntervalMs
	private var previousReleaseCount: Long? = null
	private var previousStutters: Long? = null
    private val localProbe = LocalProbeEvidence()
    private val deviceClass = StreamThermalGuard.deviceClass(context)
    private val processingPressure = StreamProcessingPressure()
    private var lastThermal: ThermalSnapshot? = null
	@Volatile var advisoryKbps: Int? = null
		private set

	private val tick = object: Runnable
	{
		override fun run()
		{
			if(!running)
				return
			sample()
			handler.postDelayed(this, 1000)
		}
	}

	fun start()
	{
		if(running || finished)
			return
		running = true
        log("Feedback A/B: configured arm=" + configuredFeedbackInterval + " ms; native feedback log reports actual guard (Away/high RTT may use 4 ms). Separate same-game runs required.")
		handler.post(tick)
	}

	private fun sample()
	{
		val raw = runCatching { statsProvider() }.getOrNull() ?: return
		if(raw.size < 7)
			return
		recoverySkipped = raw.getOrNull(20) ?: 0L
		decoderRejected = raw.getOrNull(21) ?: 0L
		renderDropped = raw.getOrNull(22) ?: 0L
        awayVideoReorder = raw.getOrNull(37) ?: 0L
        awayAudioReorder = raw.getOrNull(38) ?: 0L
		val networkLost = (raw[3] - recoverySkipped).coerceAtLeast(0)
		val ackAt = raw.getOrNull(24) ?: 0L
		// JNI already gates raw[0] to a fresh genuine ACK. Display that sample even if
		// the same ACK is still the newest one; hiding it made every CSV RTT blank.
		val newAck = ackGate.observe(raw[0], raw.getOrNull(25), ackAt)
		val now = StreamStatsSample(
			timeMs = SystemClock.elapsedRealtime(), rttUs = if(raw[0] > 0L) raw[0] else 0L, videoBytes = raw[1], framesAssembled = raw[2], framesLost = networkLost,
			framesSubmitted = raw[4], framesDecoded = raw[5], lossHundredths = raw[6],
				packetsReceivedTotal = raw.getOrNull(18), packetsLostTotal = raw.getOrNull(19),
				decoderRejectsTotal = raw.getOrNull(21), lateRenderDropsTotal = raw.getOrNull(22), releaseFailuresTotal = raw.getOrNull(32))
		val prior = prev
		val background = runCatching { backgrounded() }.getOrDefault(false)
		val rates = StreamStatsMath.rates(prior, now)
		val releaseCount = raw.getOrNull(27)
		val oldRelease = previousReleaseCount
		val releaseFps = if(releaseCount != null && oldRelease != null && prior != null && now.timeMs > prior.timeMs && releaseCount >= oldRelease)
			(releaseCount - oldRelease) * 1000.0 / (now.timeMs - prior.timeMs) else null
		previousReleaseCount = releaseCount
		prev = now
		if(newAck) rates.rttMs?.takeIf { it.isFinite() && it > 0.0 }?.let {
            reportAckCount++
            reportAckPeak = maxOf(reportAckPeak ?: it, it)
            reportRecentAck.addLast(it)
            if(reportRecentAck.size > 120) reportRecentAck.removeFirst()
        }
        acc.add(now.timeMs, rates.lossPercent, rates.bitrateKbps, now.framesLost, rates.rttMs.takeIf { newAck && !background })
		ticks++
		val link = runCatching { BitrateAuto.readLink(context) }.getOrNull()
		runCatching { linkSnapshot(link) }
        val old = previousLink
		val fecNow = raw.getOrNull(8) ?: 0L
		val changed = link?.networkHandle != old?.networkHandle || link?.family != old?.family
		if(changed) {
			diagnosticAckWindow.clear()
			handover.changed(now.timeMs)
			networkChanged = true
			handoverSamples = 5
			if(old != null) saveCellularSegment(old.family)
			log("Network: handover #" + handover.generation + " at " + (now.timeMs - csvStartMs) + " ms: " +
				(old?.label ?: "unknown") + " -> " + (link?.label ?: "unknown") +
				"; reassessing live loss/throughput; console receives native congestion feedback, launch request unchanged")
			segment = null
			cleanSegmentSamples = 0
			previousFec = fecNow
			val learned = if(away && classKey != null && link != null && link.family in setOf("mobile-lte", "mobile-nsa", "mobile-nr", "wifi"))
				runCatching { BitrateAuto.loadLearned(context, link.family, consoleScope) }.getOrNull() else null
			val cap = link?.takeIf { it.transport == AutoTransport.CELLULAR }?.let {
				val quality = com.hdrdualcontroller.app.common.Preferences(context).bitrateQualityPriority
				BitrateAutoLogic.linkCapKbps(AutoInputs(away, it.transport, it.linkMbps, it.rssi, it.freqMhz,
					1920, 1080, 60, null, radioFamily = it.family, qualityPriority = quality), requestedKbps).first
			}
			livePath.handover(learned, cap, link?.family in setOf("mobile-lte", "mobile-nsa", "mobile-nr", "wifi"))
			log("Bitrate: new path advisory baseline " + livePath.estimateKbps + " kbps; learned=" + (learned ?: "none"))
			previousLink = link
		}
		val known = link != null && link.transport != AutoTransport.UNKNOWN
		val settling = handover.settling(now.timeMs, !changed && known, rates.lossPercent, rates.lostFps ?: 0.0, rates.bitrateKbps)
		// Do not train either radio on mixed-path or immediate recovery intervals.
		if(settling || !known) {
			segment = null
			cleanSegmentSamples = 0
		} else if(segment == null) {
			segment = SessionQualityAccumulator(requestedKbps, now.timeMs)
			segmentFecStart = fecNow
			segmentFecLast = fecNow
			segment?.add(now.timeMs, 0.0, null, now.framesLost, null)
		} else if(prior != null && link != null && link.transport != AutoTransport.UNKNOWN) {
			segment?.add(now.timeMs, rates.lossPercent, rates.bitrateKbps, now.framesLost, rates.rttMs.takeIf { newAck && !background })
			segmentFecLast = fecNow
			if(rates.lossPercent < 0.5 && (rates.lostFps ?: 1.0) < 0.5 && (rates.bitrateKbps ?: 0.0) > 0)
				cleanSegmentSamples++
		}
		val idrNow = raw.getOrNull(17) ?: 0L
		// IDR requests also arise from local codec pressure. They are not capacity evidence.
		val previousFecValue = previousFec
		previousFec = fecNow
		val newFecBurst = !settling && previousFecValue != null && fecNow > previousFecValue && now.timeMs - lastFecPenaltyMs >= 3000
		if(newFecBurst) lastFecPenaltyMs = now.timeMs
		val estimate = if(!changed && prior != null && rates.bitrateKbps != null && link != null && link.transport != AutoTransport.UNKNOWN && old != null && link.networkHandle == old.networkHandle && link.family == old.family)
			if(settling) {
				// Permit real congestion to reduce the advisory promptly, but no upward probes until stable.
				if(rates.lossPercent >= 1.0 || (rates.lostFps ?: 0.0) >= 1.0)
					livePath.update(rates.lossPercent, rates.lostFps ?: 0.0, false, null, null, null, now.timeMs)
				else livePath.estimateKbps
			} else livePath.update(rates.lossPercent, rates.lostFps ?: 0.0, newFecBurst, rates.bitrateKbps, rates.rttMs.takeIf { newAck && !background }, raw.getOrNull(16), now.timeMs)
		else livePath.estimateKbps
		val thermal = thermalSnapshot()
        val decodeMs = raw.getOrNull(13)?.takeIf { it > 0 }?.div(1000.0)
        if(processingPressure.sample(!background && !settling && (away || newAck), rates.rttMs, decodeMs, away)) {
            log(if(away) "Processing protection: five Away samples with decoder delay >=16 ms; WAN RTT is not a processing signal" else "Processing protection: five consecutive fresh samples with RTT >=12 ms and decode >=4.5 ms; cause unconfirmed; reduce optional processing and hold higher Auto probes")
            reduceOptionalProcessing()
        }
        val thermalLimit = minOf(ThermalPolicy.capKbps(thermal.peak, deviceClass), ThermalPolicy.capKbps(thermal.current, deviceClass))
        val pressureLimit = if(processingPressure.sustained) 20000 else BitrateAutoLogic.MAX_KBPS
        advisoryKbps = if(classKey != null) minOf(estimate, thermalLimit, pressureLimit) else null
        if(thermal != lastThermal || ticks % 30 == 0) {
            log("Thermal: elapsed=${now.timeMs - csvStartMs} ms, status=${thermal.label}, peak=${thermal.peak.name.lowercase()}, requested=$requestedKbps kbps, received=${rates.bitrateKbps ?: "unknown"} kbps, RTT=${rates.rttMs ?: "unknown"} ms, decode avg=${decodeMs ?: "unknown"} ms, render drops=$renderDropped, advisory=${advisoryKbps ?: "manual"}; console controls live bitrate")
            lastThermal = thermal
        }
		if(raw.size >= 33) {
            val uptime = android.os.SystemClock.uptimeMillis()
            val pad = com.hdrdualcontroller.app.dualsense.liveControllerTiming.snapshot(uptime * 1_000_000L)
            val controllerFields = listOf(pad.rateHz, pad.maxIntervalMs, pad.jitterMs, pad.samples.toDouble(),
                com.hdrdualcontroller.app.dualsense.ControllerSubmissionRate.perSecond(uptime),
                com.hdrdualcontroller.app.dualsense.ControllerDispatchLatency.averageMs())
            val csvRates = if(background) rates.copy(decodedFps = null) else rates
            log(PerformanceCsv.prefix + PerformanceCsv.row(now.timeMs - csvStartMs, csvRates, if(background) null else releaseFps, raw, networkLost,
                HandoverWindow.radioCode(link?.family), handover.generation, settling, advisoryKbps, controllerFields, background))
        }
		if(classKey != null && link != null && handoverSamples > 0 && prior != null && old?.networkHandle == link.networkHandle && old?.family == link.family) {
			handoverSamples--
			log("Bitrate: handover reassessment: " + link.label + ", measured " + (rates.bitrateKbps?.toInt()?.toString() ?: "unknown") +
				" kbps; estimated safe rate " + estimate + " kbps (advisory); loss " + String.format(java.util.Locale.US, "%.2f", rates.lossPercent) +
				"%; lost frames/s " + (rates.lostFps ?: 0.0) + "; console controls live encoder target")
		}
		// Compare genuine unique ACKs only. Repeated overlay samples are not additional measurements.
        if(newAck && !background && !changed) rates.rttMs?.takeIf { it.isFinite() && it > 0 }?.let {
            diagnosticAckWindow.addLast(it)
            if(diagnosticAckWindow.size > 60) diagnosticAckWindow.removeFirst()
        }
        if(ticks % 30 == 0 && diagnosticAckWindow.isNotEmpty()) {
            val sorted = diagnosticAckWindow.sorted()
            val p50 = (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
            val p95 = sorted[(kotlin.math.ceil(sorted.size * 0.95).toInt() - 1).coerceAtLeast(0)]
            log(String.format(java.util.Locale.US, "Latency: unique ACK window n=%d median=%.2f ms p95=%.2f ms max=%.2f ms; not input-to-photon",
                sorted.size, p50, p95, sorted.last()))
        }
        val stutters = raw.getOrNull(28)
		val newStutter = stutters != null && previousStutters?.let { stutters > it } == true
		previousStutters = stutters
        if(!away) localProbe.sample(now.timeMs, requestedKbps, rates.bitrateKbps,
            rates.rttMs.takeIf { newAck && !background }, rates.lossPercent,
            rates.lostFps, listOf(8, 20, 21, 22, 28, 32).map { raw.getOrNull(it) },
            !background && !settling && known && !networkChanged && prior != null &&
                !processingPressure.sustained && thermal.current.code < ThermalLevel.MODERATE.code,
            raw.getOrNull(26)?.takeIf { it > 0L }?.div(1000.0))
		val ackSpike = newAck && rates.rttMs?.let { it > 10.0 } == true
        if(ackSpike) log("RTT spike context: elapsed=" + (now.timeMs - csvStartMs) + " ms, ACK monotonic us=" + ackAt +
            ", RTT=" + rates.rttMs + " ms, network=" + (link?.label ?: "unknown") + ", RSSI=" + (link?.rssi ?: "unknown") +
            " dBm, link=" + (link?.linkMbps ?: "unknown") + " Mbps, freq=" + (link?.freqMhz ?: "unknown") +
            " MHz, handover=" + changed + ", background=" + background + "; Wi-Fi snapshot is correlation, not cause")
		if(newStutter || ackSpike) {
			log("Timing: new release stutter=" + newStutter + ", fresh ACK RTT ms=" + (rates.rttMs ?: "unavailable") +
				", release window max ms=" + (raw.getOrNull(29)?.div(1000.0) ?: "unavailable") +
				", input-to-surface window max ms=" + (raw.getOrNull(31)?.div(1000.0) ?: "unavailable") +
				", loss=" + rates.lossPercent + "%, lost frames/s=" + (rates.lostFps ?: "unavailable") +
				", audio queue ms=" + (raw.getOrNull(15)?.div(10.0) ?: "unavailable"))
		}
		val consoleTarget = if(raw.size > 16) raw[16] else 0L
		val idrRequests = idrNow
		if(consoleTarget > 0 && consoleTarget != previousConsoleTarget) {
			log("Bitrate: console-reported target changed " + previousConsoleTarget + " -> " + consoleTarget +
				" kbps; this is console telemetry, not a client encoder command")
			previousConsoleTarget = consoleTarget
		}
		if(consoleTarget > 0 && (minConsoleTarget == 0 || consoleTarget < minConsoleTarget))
			minConsoleTarget = consoleTarget.toInt()
		fecFailedLast = if(raw.size > 8) raw[8] else 0L
		lastExtra = " ACK observations=" + (raw.getOrNull(25) ?: 0L) + ", session max ACK RTT=" + (raw.getOrNull(26)?.takeIf { it > 0 }?.let { String.format(java.util.Locale.US, "%.2f ms", it / 1000.0) } ?: "unavailable") + ", latest control ACK RTT=" + (rates.rttMs?.let { String.format(java.util.Locale.US, "%.2f ms", it) } ?: "unavailable") + ", startup RTT=" + (raw.getOrNull(23)?.takeIf { it > 0 }?.let { String.format(java.util.Locale.US, "%.2f ms", it / 1000.0) } ?: "unavailable") + ", network=" + (link?.label ?: "unknown") + ", cellular downstream link hint=" +
			(link?.takeIf { it.transport == AutoTransport.CELLULAR }?.linkMbps?.let { "$it Mbps" } ?: "unknown") + ", console target_bitrate=" + (if(consoleTarget > 0) "$consoleTarget kbps" else "unknown") + ", fec recovered " + (if(raw.size > 7) raw[7] else 0) + " / failed " + (if(raw.size > 8) raw[8] else 0) +
			", keyframe requests " + idrRequests + ", recovery skips " + recoverySkipped + ", decoder input rejects " + decoderRejected + ", late render drops " + renderDropped + ", video demand=" +
			(if(rates.bitrateKbps == null) "unknown" else if(rates.lossPercent < 0.5 && consoleTarget > 0 && consoleTarget < requestedKbps * 0.7) "console target below launch request; capacity unproven" else if(rates.lossPercent < 0.5 && rates.bitrateKbps < requestedKbps * 0.7) "low payload (scene or console limited; capacity unproven)" else "active or impaired")
		if(ticks % 5 == 0)
			log("Bitrate: live sample: launch request " + requestedKbps + " kbps, advisory safe rate " + (advisoryKbps?.let { "$it kbps" } ?: "off (manual)") + ", received " +
				(rates.bitrateKbps?.toInt()?.let { "$it kbps" } ?: "unknown") + ", interval loss " +
				String.format(java.util.Locale.US, "%.2f", rates.lossPercent) + "%," + lastExtra)
		if(ticks == 31) // after 30 s: evidence of what the console really delivers
			log("Bitrate: after 30 s the stream delivers avg " + acc.avgKbps + " kbps, peak " + acc.peakKbps + " kbps (requested " + requestedKbps +
				" kbps), avg loss " + String.format(java.util.Locale.US, "%.2f", acc.avgLoss) + "%, lost frames " + acc.lostFrames + "," + lastExtra)
		if(ticks == 31 && acc.avgKbps > 0 && requestedKbps > 0)
		{
			val pct = acc.avgKbps * 100 / requestedKbps
			if(pct < 60)
				log("Bitrate: the console delivers only " + pct + "% of the requested " + requestedKbps + " kbps (it may cap or adapt the bitrate, or the picture is simple); the requested value is what was sent in the launch request")
		}
	}

	/** Learn only identified LTE/NR segments, never unknown NSA or a mixed interval. */
	private fun saveCellularSegment(family: String) {
		if(!away || classKey == null || family !in setOf("mobile-lte", "mobile-nsa", "mobile-nr")) return
		val a = segment ?: return
		val rawHistory = a.toHistory()
		if(cleanSegmentSamples >= 15) runCatching { BitrateAuto.recordUploadEvidence(context, a.goodP90Kbps) }
		if(rawHistory.durationSec < 10) return
        val failed = (segmentFecLast - segmentFecStart).coerceAtLeast(0).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        val h = awayOutcome(rawHistory.copy(thermalPeakCode = thermalSnapshot().peak.code, processingPressure = processingPressure.sustained), a.goodP90Kbps, a.goodPeriods, a.maxLoss, failed)
        if((h.processingPressure || h.thermalPeakCode >= ThermalLevel.MODERATE.code) && !h.awayBadVerdict) return
        runCatching { BitrateAuto.store(context, BitrateAuto.awayHistoryKey(family, consoleScope), h) }
		val previous = runCatching { BitrateAuto.loadLearned(context, family, consoleScope) }.getOrNull()
		val next = BitrateAutoLogic.learnCellularSegment(previous, requestedKbps, h, if(a.goodPeriods >= 25) a.goodP90Kbps else 0, failed, a.maxLoss)
		if(next != null && next != previous) {
			runCatching { BitrateAuto.storeLearned(context, family, next, consoleScope) }
			log("Bitrate: separate " + family + " segment learning: " + h.durationSec + " s, " + next + " kbps for next launch")
		}
	}

    private fun awayOutcome(h: AutoHistory, p90: Int, goodPeriods: Int, maxLoss: Double, failed: Int): AutoHistory {
        val bad = h.durationSec >= 10 && (h.avgLossPercent >= 2.0 || h.lostFramesPerMin > 20 || failed >= 5 || maxLoss >= 10)
        val safe = if(bad) {
            val factor = if(failed >= 15 || h.lostFramesPerMin > 60 || maxLoss >= 10) .6 else .8
            (h.level * factor).toInt().coerceAtLeast(BitrateAutoLogic.AWAY_MIN_KBPS)
        } else 0
        return h.copy(awayBadVerdict = bad, awaySafeKbps = safe,
            awayVerifiedKbps = if(bad) 0 else BitrateAutoLogic.awayVerifiedRate(h, p90, goodPeriods, maxLoss, failed))
    }

	/** Ends the monitoring, logs the per-session summary and stores it. Safe to call more than once. */
	fun finish()
	{
		if(finished)
			return
		finished = true
		running = false
		handler.removeCallbacks(tick)
		if(acc.samples == 0)
			return
		val thermal = thermalSnapshot()
        val h = acc.toHistory().let {
            val observed = it.copy(thermalPeakCode = thermal.peak.code, thermalMonitored = thermal.monitored, processingPressure = processingPressure.sustained)
            if(away && !networkChanged) awayOutcome(observed, acc.goodP90Kbps, acc.goodPeriods, acc.maxLoss, fecFailedLast.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            else if(away) observed
            else observed.copy(localProbeReady = localProbe.ready && !networkChanged &&
                !processingPressure.sustained && thermal.peak.code < ThermalLevel.MODERATE.code,
                probeNetworkHandle = launchLink?.networkHandle)
        }
        log("Thermal: session end status=${thermal.label}, peak=${thermal.peak.name.lowercase()}, sustained processing pressure=${processingPressure.sustained}")
        val verdict = BitrateAutoLogic.verdict(h, away)
        log("Feedback A/B session: configured arm=" + configuredFeedbackInterval + " ms, duration=" + acc.durationSec +
            " s, requested=" + requestedKbps + " kbps, ACK samples=" + reportAckCount + ", recent median=" + (recentReportMedian() ?: "unavailable") +
            recentAckDetails() + ", sampled max=" + (reportAckPeak ?: "unavailable") + "; compare to other arm only with matching game/settings")
		log("Bitrate: session summary: " + acc.durationSec + " s, requested " + requestedKbps + " kbps, delivered avg " + acc.avgKbps + " / peak " + acc.peakKbps +
			" kbps, packet loss avg " + String.format(java.util.Locale.US, "%.2f", acc.avgLoss) + "% (max " + String.format(java.util.Locale.US, "%.2f", acc.maxLoss) +
			"%), network/assembly lost frames " + acc.lostFrames + " (" + String.format(java.util.Locale.US, "%.1f", acc.lostPerMin) + "/min), rtt " + (recentReportMedian()?.let { String.format(java.util.Locale.US, "%.2f ms", it) } ?: "unavailable") + " (recent unique ACK median; n=" + reportAckCount + ", sampled peak=" + (reportAckPeak?.let { String.format(java.util.Locale.US, "%.2f ms", it) } ?: "unavailable") + ")," + recentAckDetails() + "," + lastExtra + ", verdict " + verdict.name.lowercase() +
			(if(classKey == null) " (manual bitrate, not stored)" else if(networkChanged) " (Auto bitrate, mixed-path summary not stored)" else " (stored for the next Auto decision on this network)"))
        if(away) log("Away verdict: ${verdict.name.lowercase()}, launch=$requestedKbps kbps, final advisory=${advisoryKbps ?: "unavailable"} kbps, " +
            "bad path cap=${h.awaySafeKbps} kbps, verified clean requested rate=${h.awayVerifiedKbps} kbps, good payload p90=${acc.goodP90Kbps} kbps, good windows=${acc.goodPeriods}, " +
            "max loss=${acc.maxLoss}%, FEC failures=$fecFailedLast; reorder skips video=$awayVideoReorder audio=$awayAudioReorder (not wire loss); mixed path=$networkChanged; encoder is console-controlled; flat RTT is not bandwidth proof")
        if(networkChanged) {
			previousLink?.let { saveCellularSegment(it.family) }
			log("Bitrate: skipped mixed-path aggregate; only eligible identified radio segments were learned")
			return
		}
		if(away && verdict != AutoVerdict.BAD && (thermal.peak.code >= ThermalLevel.MODERATE.code || processingPressure.sustained)) {
            log("Bitrate: skipped Away path learning during thermal/processing protection; capacity not established")
            return
        }
        classKey?.let { key ->
            runCatching { BitrateAuto.store(context, key, h) }
			runCatching { BitrateAuto.storeConsoleTarget(context, key, minConsoleTarget) }
		}
		if(away && classKey != null)
		{
			// Use the same conservative short-burst policy for a stationary cellular
			// session as for handovers. Unidentified radios retain the generic history.
			if(launchLink?.family in setOf("mobile-lte", "mobile-nsa", "mobile-nr")) {
				previousLink?.let { saveCellularSegment(it.family) }
				return
			}
			if(acc.goodPeriods >= 15) runCatching { BitrateAuto.recordUploadEvidence(context, acc.goodP90Kbps) }
			val learningType: String = awayType?.takeUnless { it == "unknown" } ?: return
			val cleanQuiet = acc.avgLoss < 0.5 && acc.maxLoss < 2.0 && acc.rttMs in 1..99 && acc.goodPeriods >= (if(requestedKbps <= 4000) 25 else 45)
			val (next, why) = BitrateAutoLogic.learnAway(requestedKbps, acc.goodP90Kbps, acc.lostPerMin, fecFailedLast.toInt(), verdict, acc.durationSec, cleanQuiet, acc.maxLoss, acc.rttMs)
			val previous = runCatching { BitrateAuto.loadLearned(context, learningType, consoleScope) }.getOrNull()
			if(previous == null || verdict == AutoVerdict.BAD || acc.lostPerMin > 20 || fecFailedLast >= 5 || acc.maxLoss >= 10 || (next > requestedKbps && next != previous))
				runCatching { BitrateAuto.storeLearned(context, learningType, next, consoleScope) }
			log("Bitrate: away learning (" + learningType + "): delivered p90 of " + acc.goodPeriods + " good period(s) = " + acc.goodP90Kbps + " kbps; " + why)
		}
	}
}


