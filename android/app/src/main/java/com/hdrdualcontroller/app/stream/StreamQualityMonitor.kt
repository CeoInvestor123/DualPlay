package com.hdrdualcontroller.app.stream

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * NIXANI: samples the native stream counters every 5 s while a session is connected, logs "Bitrate:" lines (measured vs requested,
 * loss, lost frames) and, when the session ends, stores the result for the next Auto bitrate decision.
 */
class StreamQualityMonitor(
	private val context: Context,
	private val requestedKbps: Int,
	private val classKey: String?,
	private val away: Boolean,
	private val log: (String) -> Unit,
	private val statsProvider: () -> LongArray?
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
	private val awayType = BitrateAuto.currentAwayType
	private var previousLink = runCatching { BitrateAuto.readLink(context) }.getOrNull()
	private var networkChanged = false

	private val tick = object: Runnable
	{
		override fun run()
		{
			if(!running)
				return
			sample()
			handler.postDelayed(this, 5000)
		}
	}

	fun start()
	{
		if(running || finished)
			return
		running = true
		handler.postDelayed(tick, 5000)
	}

	private fun sample()
	{
		val raw = runCatching { statsProvider() }.getOrNull() ?: return
		if(raw.size < 7)
			return
		val now = StreamStatsSample(
			timeMs = SystemClock.elapsedRealtime(), rttUs = raw[0], videoBytes = raw[1], framesAssembled = raw[2], framesLost = raw[3],
			framesSubmitted = raw[4], framesDecoded = raw[5], lossHundredths = raw[6],
				packetsReceivedTotal = raw.getOrNull(18), packetsLostTotal = raw.getOrNull(19))
		val rates = StreamStatsMath.rates(prev, now)
		prev = now
		acc.add(now.timeMs, rates.lossPercent, rates.bitrateKbps, now.framesLost, rates.rttMs)
		ticks++
		val link = runCatching { BitrateAuto.readLink(context) }.getOrNull()
		if(link != null) {
			val old = previousLink
			if(old != null && (link.networkHandle != old.networkHandle || link.family != old.family)) {
				networkChanged = true
				log("Network: changed from " + old.label + " to " + link.label + "; current session kept, mixed-path learning disabled")
			}
			previousLink = link
		}
		val consoleTarget = if(raw.size > 16) raw[16] else 0L
		val idrRequests = if(raw.size > 17) raw[17] else 0L
		if(consoleTarget > 0 && (minConsoleTarget == 0 || consoleTarget < minConsoleTarget))
			minConsoleTarget = consoleTarget.toInt()
		fecFailedLast = if(raw.size > 8) raw[8] else 0L
		lastExtra = " network=" + (link?.label ?: "unknown") + ", cellular downstream link hint=" +
			(link?.takeIf { it.transport == AutoTransport.CELLULAR }?.linkMbps?.let { "$it Mbps" } ?: "unknown") + ", console target_bitrate=" + (if(consoleTarget > 0) "$consoleTarget kbps" else "unknown") + ", fec recovered " + (if(raw.size > 7) raw[7] else 0) + " / failed " + (if(raw.size > 8) raw[8] else 0) +
			", keyframe requests " + idrRequests
		if(ticks % 3 == 0)
			log("Bitrate: live sample: launch request " + requestedKbps + " kbps, received " +
				(rates.bitrateKbps?.toInt()?.let { "$it kbps" } ?: "unknown") + ", interval loss " +
				String.format(java.util.Locale.US, "%.2f", rates.lossPercent) + "%," + lastExtra)
		if(ticks == 6) // after 30 s: evidence of what the console really delivers
			log("Bitrate: after 30 s the stream delivers avg " + acc.avgKbps + " kbps, peak " + acc.peakKbps + " kbps (requested " + requestedKbps +
				" kbps), avg loss " + String.format(java.util.Locale.US, "%.2f", acc.avgLoss) + "%, lost frames " + acc.lostFrames + "," + lastExtra)
		if(ticks == 6 && acc.avgKbps > 0 && requestedKbps > 0)
		{
			val pct = acc.avgKbps * 100 / requestedKbps
			if(pct < 60)
				log("Bitrate: the console delivers only " + pct + "% of the requested " + requestedKbps + " kbps (it may cap or adapt the bitrate, or the picture is simple); the requested value is what was sent in the launch request")
		}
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
		val h = acc.toHistory()
		val verdict = BitrateAutoLogic.verdict(h, away)
		log("Bitrate: session summary: " + acc.durationSec + " s, requested " + requestedKbps + " kbps, delivered avg " + acc.avgKbps + " / peak " + acc.peakKbps +
			" kbps, packet loss avg " + String.format(java.util.Locale.US, "%.2f", acc.avgLoss) + "% (max " + String.format(java.util.Locale.US, "%.2f", acc.maxLoss) +
			"%), lost frames " + acc.lostFrames + " (" + String.format(java.util.Locale.US, "%.1f", acc.lostPerMin) + "/min), rtt " + acc.rttMs + " ms," + lastExtra + ", verdict " + verdict.name.lowercase() +
			(if(classKey != null && !networkChanged) " (stored for the next Auto decision on this network)" else " (manual bitrate, not stored)"))
		if(networkChanged) {
			log("Bitrate: skipped historical learning because the network changed during streaming")
			return
		}
		classKey?.let { key ->
			runCatching { BitrateAuto.store(context, key, h) }
			runCatching { BitrateAuto.storeConsoleTarget(context, key, minConsoleTarget) }
		}
		if(away && classKey != null)
		{
			val learningType: String = awayType ?: return
			val (next, why) = BitrateAutoLogic.learnAway(requestedKbps, acc.goodP90Kbps, acc.lostPerMin, fecFailedLast.toInt(), verdict, acc.durationSec)
			runCatching { BitrateAuto.storeLearned(context, learningType, next) }
			log("Bitrate: away learning (" + learningType + "): delivered p90 of " + acc.goodPeriods + " good period(s) = " + acc.goodP90Kbps + " kbps; " + why)
		}
	}
}
