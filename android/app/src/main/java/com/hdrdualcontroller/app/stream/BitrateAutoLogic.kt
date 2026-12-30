package com.hdrdualcontroller.app.stream

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * NIXANI: Auto bitrate. Pure logic (unit tested). The Remote Play protocol fixes the bitrate when the stream starts
 * (launch spec, "bw_kbps_sent"), so Auto picks it before the session from the link and from what the previous session
 * on the same kind of network measured, and the monitor records the result when the session ends.
 */
enum class AutoTransport { ETHERNET, WIFI, CELLULAR, UNKNOWN }

data class AutoInputs(
	val away: Boolean,
	val transport: AutoTransport,
	/** Wi-Fi link speed or OS cellular downstream bandwidth hint in Mbps, null if unknown */
	val linkMbps: Int?,
	/** Wi-Fi signal in dBm, null if unknown */
	val rssi: Int?,
	/** Wi-Fi frequency in MHz (2.4 GHz below 3000), null if unknown */
	val freqMhz: Int?,
	val width: Int,
	val height: Int,
	val fps: Int,
	val history: AutoHistory?,
	/** NIXANI v39: Settings "Home upload speed (Mbps)", null when empty */
	val homeUploadMbps: Double? = null,
	/** NIXANI v39: lowest console target_bitrate (kbps) reported in the previous away session, 0 if unknown */
	val consoleTargetKbps: Int = 0,
	/** NIXANI v39: away: the learned estimate (kbps) stored after the previous away session of this network type, null if none */
	val learnedKbps: Int? = null,
	/** Identified radio family; never infer capacity just from the 5G label. */
	val radioFamily: String? = null,
	/** Optional higher startup probe; never bypasses path or configured upload limits. */
	val qualityPriority: Boolean = false,
	/** User ceiling for this path. Auto never requests more than this. */
	val userCapKbps: Int = 0,
	/** Opt-in latency-first LAN learning; zero preserves legacy behavior. */
	val lanRttTargetMs: Int = 0
)

/** What the previous session on this kind of network used and measured. */
data class AutoHistory(
	val level: Int, // kbps requested last time
	val durationSec: Int,
	val avgLossPercent: Double,
	val lostFramesPerMin: Double,
	val peakMeasuredKbps: Int,
	val rttMs: Int,
    val loadedAckSamples: Int = 0,
    val loadedHighRttSamples: Int = 0
)

data class AutoDecision(val kbps: Int, val reason: String)

enum class AutoVerdict { GOOD, BAD, NEUTRAL, TOO_SHORT }

object BitrateAutoLogic
{
	const val MIN_KBPS = 2000
	const val MAX_KBPS = 100000

	/** Highest sensible bitrate for the resolution and frame rate (local network, strong link). */
	fun ceilingKbps(width: Int, height: Int, fps: Int): Int
	{
		val base = when
		{
			height >= 1080 -> 30000
			height >= 720 -> 15000
			height >= 540 -> 8000
			else -> 4000
		}
		val scaled = if(fps in 1..45) base * 7 / 10 else base
		return round500(scaled)
	}

	fun floorKbps(width: Int, height: Int, fps: Int) = max(MIN_KBPS, round500(ceilingKbps(width, height, fps) / 5))

	/** Local 5 GHz / ethernet can probe above the 30 Mbps baseline when the link is strong and loss stays at zero. */
	fun localCeilingKbps(width: Int, height: Int, fps: Int): Int
	{
		val base = ceilingKbps(width, height, fps)
		return if(height >= 1080 && fps >= 50) 45000 else base
	}

	/**
	 * Android TV boxes sometimes report a 6 Mbps Wi-Fi PHY beside a strong RSSI.
	 * That number is not capacity. Discard a PHY that cannot occur at the measured signal.
	 */
	fun credibleWifiLinkMbps(linkMbps: Int?, rssi: Int?, freqMhz: Int?): Int?
	{
		val link = linkMbps?.takeIf { it > 0 } ?: return null
		val signal = rssi ?: return link
		val floor = when
		{
			signal >= -50 -> 72
			signal >= -60 -> 48
			signal >= -67 -> 24
			else -> 0
		}
		if(floor > 0 && link < floor)
			return null
		// 5/6 GHz at a usable signal also cannot sit at the 802.11b 6 Mbps floor.
		if((freqMhz ?: 5000) >= 3000 && signal >= -70 && link < 12)
			return null
		return link
	}

	/** What the link alone can carry, as a share of the ceiling. */
	fun linkCapKbps(i: AutoInputs, ceiling: Int): Pair<Int, String>
	{
		return when(i.transport)
		{
			AutoTransport.ETHERNET -> Pair(ceiling, "ethernet")
			AutoTransport.CELLULAR ->
			{
				// Android's bandwidth estimate is a hint, not measured end-to-end throughput.
				val hint = i.linkMbps?.takeIf { it > 0 }
				val fraction = when(i.radioFamily) {
					"mobile-nr", "mobile-nsa" -> if(i.qualityPriority) 850L else 750L
					"mobile-lte" -> if(i.qualityPriority) 750L else 650L
					else -> 600L
				}
				val cap = if(hint == null) ceiling * 2 / 3 else min(ceiling, (hint.toLong() * fraction).coerceAtMost(ceiling.toLong()).toInt())
				// Floor the rounding so the hint-based budget is not inflated.
				Pair(max(MIN_KBPS, cap / 500 * 500), "mobile data; downstream hint " + (hint?.toString() ?: "unknown") + " Mbps; budget " + fraction / 10 + "%")
			}
			AutoTransport.UNKNOWN -> Pair(round500(ceiling / 2), "unknown link")
			AutoTransport.WIFI ->
			{
				val reported = i.linkMbps ?: 0
				val link = credibleWifiLinkMbps(i.linkMbps, i.rssi, i.freqMhz) ?: 0
				val rssi = i.rssi ?: -70
				val ghz24 = (i.freqMhz ?: 5000) < 3000
				var cap = when
				{
					link >= 600 && rssi >= -60 -> ceiling
					link >= 300 && rssi >= -67 -> ceiling * 7 / 10
					link >= 150 && rssi >= -72 -> ceiling / 2
					link > 0 -> ceiling / 3
					rssi >= -60 -> ceiling
					rssi >= -67 -> ceiling * 7 / 10
					rssi >= -72 -> ceiling / 2
					else -> ceiling / 3
				}
				// never ask for more than a quarter of a credible radio rate
				if(link > 0)
					cap = min(cap, link * 1000 / 4)
				if(ghz24)
					cap = min(cap, 12000)
				val phy = if(reported > 0 && link == 0) "reported " + reported + " Mbps ignored as implausible; RSSI-only" else link.toString() + " Mbps"
				Pair(max(MIN_KBPS, round500(cap)), (if(ghz24) "2.4 GHz Wi-Fi" else "5/6 GHz Wi-Fi") + " " + phy + " " + rssi + " dBm")
			}
		}
	}

	fun verdict(h: AutoHistory, away: Boolean): AutoVerdict
	{
		if(h.durationSec < 45)
			return AutoVerdict.TOO_SHORT
		if(h.avgLossPercent > 2.0 || h.lostFramesPerMin > 30.0)
			return AutoVerdict.BAD
		val reached = h.peakMeasuredKbps >= h.level * 7 / 10
		val rttOk = h.rttMs <= 0 || h.rttMs < (if(away) 100 else 40)
		if(h.avgLossPercent < 0.5 && h.lostFramesPerMin < 5.0 && reached && rttOk)
			return AutoVerdict.GOOD
		return AutoVerdict.NEUTRAL
	}

	/**
	 * A short or low-demand session with no loss does not measure path capacity. The requested rate and the
	 * received peak stay distinct: a 2000 kbps request that delivered 832 kbps is quiet video, not a 2000 cap.
	 */
	fun uninformativeCleanHistory(h: AutoHistory): Boolean
	{
		if(h.avgLossPercent >= 0.5 || h.lostFramesPerMin >= 5.0)
			return false
		if(h.durationSec < 45)
			return true
		// Pause / static HEVC VBR can deliver well under 1 Mbps on a clean link.
		// That received peak is scene demand, never a measured path cap.
		if(h.peakMeasuredKbps in 1..1500)
			return true
		return h.peakMeasuredKbps < h.level * 7 / 10
	}

	const val AWAY_START_KBPS = 8000
	const val AWAY_MIN_KBPS = MIN_KBPS
	const val AWAY_MAX_KBPS = 30000
	const val AWAY_STEP_UP_KBPS = 2500

	// A bounded next-launch experiment, not measured capacity. Larger step at very low requests.
	private fun quietProbe(requested: Int) = (requested + if(requested < 4000) 2000 else 1000).coerceIn(AWAY_MIN_KBPS, AWAY_MAX_KBPS)

	/**
	 * Learn from a known radio segment without crediting the previous network or
	 * treating a low-demand picture as a measured capacity. A mixed transition
	 * interval is excluded by the monitor. Upward probes are not capacity measurements.
	 */
	fun learnCellularSegment(previous: Int?, requested: Int, h: AutoHistory, p90: Int, fecFailed: Int, maxLoss: Double = h.avgLossPercent): Int? {
		if(h.durationSec < 10) return null
		val bad = h.avgLossPercent > 2.0 || h.lostFramesPerMin > 20.0 || fecFailed >= 5
		val baseline = (previous ?: requested).coerceIn(AWAY_MIN_KBPS, AWAY_MAX_KBPS)
		if(bad) {
			val factor = if(h.lostFramesPerMin > 60 || fecFailed >= 15 || h.avgLossPercent > 10) 0.6 else 0.8
			return (min(baseline, requested) * factor).toInt().coerceAtLeast(AWAY_MIN_KBPS)
		}
		if(h.durationSec >= 45 && maxLoss < 2.0 && fecFailed == 0 && verdict(h, true) == AutoVerdict.GOOD && p90 >= requested * 0.7)
			return max(baseline, min(requested + AWAY_STEP_UP_KBPS, baseline + AWAY_STEP_UP_KBPS)).coerceAtMost(AWAY_MAX_KBPS)
		// A quiet but continuously delivered clean session is not a capacity test.
		// Permit a small next-session probe only after 60 s with nonzero good payload,
		// not during a poor or short radio segment. Launch remains path/upload capped.
		if((previous == null || previous <= requested) && fecFailed == 0 && maxLoss < 2.0 && h.durationSec >= (if(requested <= 4000) 30 else 60) && h.avgLossPercent < 0.5 && h.lostFramesPerMin < 5.0 && p90 > 0 && p90 < requested * 0.7 && h.rttMs in 1..99)
			return quietProbe(requested)
		return previous
	}

	/**
	 * NIXANI v39: away-from-home Auto learns from the previous away session of the same network type (Wi-Fi or mobile data). The learned value is
	 * the estimate stored after that session; the request for the next session is derived from it here.
	 */
	fun decideAway(i: AutoInputs): AutoDecision
	{
		val learned = i.learnedKbps
		// A Wi-Fi PHY rate is not WAN capacity. Leave more headroom on unmeasured paths.
        val limit = ceilingKbps(i.width, i.height, i.fps)
        val budget = linkCapKbps(i, limit).first
        val share = when {
            i.homeUploadMbps != null && i.homeUploadMbps > 0 -> 100
            i.transport == AutoTransport.CELLULAR && i.radioFamily in setOf("mobile-nr","mobile-nsa") -> if(i.qualityPriority) 65 else 50
            i.transport == AutoTransport.CELLULAR -> if(i.qualityPriority) 55 else 40
            else -> if(i.qualityPriority) 68 else 60
        }
        val prior = i.history
        val collapsedFloor = prior != null && prior.level <= MIN_KBPS
        val cold = when {
            collapsedFloor -> max(MIN_KBPS, budget * share / 100)
            prior != null && (prior.avgLossPercent >= 1.0 || prior.lostFramesPerMin >= 10) -> min(budget, prior.level * 4 / 5)
            else -> max(MIN_KBPS, budget * share / 100)
        }
		var kbps = learned?.takeIf { it > 0 } ?: cold
		var why = if(learned != null && learned > 0) "learned from previous away session: $learned kbps" else "first away session: $cold kbps"
		val h = i.history
		// A previous 2000 kbps floor launch is not a measured WAN cap. Loss on that
		// collapsed request must not pin the next Auto start to 2000 kbps.
		if(cold >= AWAY_START_KBPS && (learned == null || learned <= MIN_KBPS) && (h == null || h.level <= MIN_KBPS))
		{
			kbps = cold
			why = "previous " + (h?.level ?: learned ?: MIN_KBPS) + " kbps launch was the Auto floor, not a measured path cap: using current-path start " + cold + " kbps"
		}
		// A clean short or low-demand 2000 kbps history is not a WAN cap. Keep genuine congestion reductions.
		if(learned != null && learned > 0 && learned < cold &&
			(h == null && learned <= MIN_KBPS || h != null && uninformativeCleanHistory(h)))
		{
			kbps = cold
			why = "previous away history was too short or low-demand to judge (requested " +
				(h?.level ?: learned) + " kbps, received peak " + (h?.peakMeasuredKbps ?: 0) +
				" kbps): using the current-path start " + cold + " kbps instead of learned " + learned
		}
		// Repair legacy low estimates after a clean, active session. Do not override
		// a recent congestion reduction (learned < prior request) or missing evidence.
		if(learned != null && learned in MIN_KBPS..3999 && h != null && learned > h.level &&
			h.durationSec >= 60 && h.avgLossPercent < 0.5 && h.lostFramesPerMin < 5.0 &&
			h.peakMeasuredKbps > 0 && h.rttMs in 1..99) {
			kbps = max(kbps, min(budget, h.level + AWAY_STEP_UP_KBPS))
			why += "; bounded low-history recovery probe"
		}
		// Old learned floors without corresponding recent segment evidence are not a measured cap.
		// Probe by at most 1 Mbps, still limited by current radio and configured home upload.
		if(i.transport == AutoTransport.CELLULAR && learned != null && learned in MIN_KBPS..2999 && h == null) {
			kbps = max(kbps, min(budget, learned + 1000))
			why += "; bounded probe of uncorroborated cellular history"
		}
		if(i.qualityPriority) why += "; quality-priority Auto"
		var uploadCap = 0
		if(i.homeUploadMbps != null && i.homeUploadMbps > 0.0)
		{
			uploadCap = max(MIN_KBPS, (i.homeUploadMbps * 1000.0 * 0.80).toInt())
			if(kbps > uploadCap)
			{
				kbps = uploadCap
				why += "; capped at 80% of the home upload speed (" + uploadCap + " kbps)"
			}
		}
		// Historical encoder targets reflect scene demand, not a persistent path limit.
		val awayMax = if(i.userCapKbps > 0) min(AWAY_MAX_KBPS, i.userCapKbps) else AWAY_MAX_KBPS
		val pathCap = min(awayMax, min(ceilingKbps(i.width, i.height, i.fps), linkCapKbps(i, ceilingKbps(i.width, i.height, i.fps)).first))
		val effectiveCap = if(uploadCap > 0) min(pathCap, uploadCap) else pathCap
		kbps = kbps.coerceIn(min(AWAY_MIN_KBPS, effectiveCap), effectiveCap)
		val lossHistory = h != null && (h.avgLossPercent >= 1.0 || h.lostFramesPerMin >= 10.0)
		val lossTracksBitrate = h != null && h.avgLossPercent >= 1.0 && h.rttMs >= 40
		if(i.height >= 1080 && lossHistory && kbps < 5000 && effectiveCap >= 5000 && !lossTracksBitrate)
		{
			kbps = 5000
			why += "; 1080p floor 5000 kbps because loss did not track a lower bitrate"
		}
		why += "; current path cap " + effectiveCap + " kbps"
		return AutoDecision(kbps, why + " [away, home upload " + (if(uploadCap > 0) String.format(java.util.Locale.US, "%.1f", i.homeUploadMbps) + " Mbps -> cap " + uploadCap + " kbps" else "not set") + "]")
	}

	/**
	 * NIXANI v39: the estimate stored after an away session. Clean session with demonstrated demand: increase cautiously, but it may
	 * rise by at most 2.5 Mbps over the requested rate and only after a clean session. Congested sessions of at least 10 seconds
	 * reduce the next request, more sharply for severe loss. Otherwise the estimate stays at the requested rate.
	 */
	fun learnAway(requestedKbps: Int, p90GoodKbps: Int, lostPerMin: Double, fecFailed: Int, verdict: AutoVerdict, durationSec: Int, cleanQuiet: Boolean = false, maxLoss: Double = 0.0, rttMs: Int = 0): Pair<Int, String>
	{
		val flatRtt = rttMs in 1..39
		val bad = !flatRtt && (lostPerMin > 20.0 || fecFailed >= 5 || verdict == AutoVerdict.BAD)
		var next: Int
		var why: String
		if(bad && durationSec >= 10)
		{
			val factor = when {
                durationSec >= 60 && lostPerMin > 100 && fecFailed >= 15 && maxLoss >= 15.0 -> 0.5
                lostPerMin > 60.0 || fecFailed >= 15 -> 0.6
                else -> 0.8
            }
			next = (requestedKbps * factor).toInt()
			why = "congested session (" + fmt1(lostPerMin) + " lost frames/min, " + fecFailed + " FEC failures): " + factor + " x requested " + requestedKbps + " = " + next
		}
		else if(requestedKbps <= 4000 && cleanQuiet && durationSec >= 30 && maxLoss < 2.0 &&
            fecFailed == 0 && lostPerMin < 5.0 && p90GoodKbps > 0)
        {
            next = quietProbe(requestedKbps)
            why = "clean low-rate recovery probe; not measured capacity"
        }
		else if(durationSec < 45)
		{
			next = requestedKbps
			why = "session too short for an increase (" + durationSec + " s): keeping " + requestedKbps
		}
		else if(verdict == AutoVerdict.GOOD && maxLoss < 2.0 && fecFailed == 0 && p90GoodKbps >= requestedKbps * 0.7)
		{
			next = requestedKbps + AWAY_STEP_UP_KBPS
			why = "clean session with demonstrated demand: cautiously increasing requested bitrate"
		}
		else if(cleanQuiet && fecFailed == 0 && durationSec >= 60 && lostPerMin < 5.0 && p90GoodKbps > 0 && p90GoodKbps < requestedKbps * 0.7)
		{
			next = quietProbe(requestedKbps)
			why = "clean low-demand video: bounded next-launch probe, not measured capacity"
		}
		else
		{
			next = requestedKbps
			why = "no confirmed congestion or headroom: keeping requested bitrate; low scene demand is not a bandwidth limit"
		}
		if(flatRtt && durationSec >= 60 && requestedKbps < 11000)
		{
			next = max(next, min(11000, requestedKbps + AWAY_STEP_UP_KBPS))
			why = "RTT stayed flat, so the path can take a higher request: " + next + " kbps"
		}
		next = next.coerceIn(AWAY_MIN_KBPS, AWAY_MAX_KBPS)
		return Pair(next, why + "; learned " + next + " kbps (range " + AWAY_MIN_KBPS + "-" + AWAY_MAX_KBPS + ")")
	}

	fun decide(i: AutoInputs): AutoDecision
	{
		if(i.away)
			return decideAway(i)
		val baseCeiling = ceilingKbps(i.width, i.height, i.fps)
		val floor = floorKbps(i.width, i.height, i.fps)
		val (linkCap, linkText) = linkCapKbps(i, baseCeiling)
		// Only a link that already reaches the normal ceiling may probe higher.
		val strongCeiling = localCeilingKbps(i.width, i.height, i.fps).let { base ->
			if(i.userCapKbps > 50000 && i.height >= 1080 && i.fps >= 50) i.userCapKbps else base
		}
		val ceiling = if(linkCap >= baseCeiling) strongCeiling else baseCeiling
		val maxAllowed = (if(linkCap >= baseCeiling) ceiling else linkCap).let { allowed ->
			if(i.userCapKbps > 0) min(allowed, i.userCapKbps) else allowed
		}
        val first = min(maxAllowed, round500(ceiling * 5 / 6))
        val step = max(2000, round500(ceiling / 6))
        val h = i.history
		var kbps: Int
		var why: String
		if(h == null)
		{
			kbps = first
			why = "first session on this kind of network"
		}
		else
		{
			when(verdict(h, i.away))
			{
				AutoVerdict.BAD ->
				{
					kbps = if(i.away) round500(h.level * 4 / 5) else round500(h.level * 3 / 4)
					why = "last session had loss (avg " + fmt1(h.avgLossPercent) + "%, " + fmt1(h.lostFramesPerMin) + " lost frames/min): down from " + h.level
				}
				AutoVerdict.GOOD ->
				{
					if(i.away && h.lostFramesPerMin > 20.0)
					{
						kbps = h.level
						why = "last session was clean otherwise but had " + fmt1(h.lostFramesPerMin) + " lost frames/min (over 20): not stepping up, keeping " + h.level
					}
					else
					{
					kbps = h.level + step
					why = "last session was clean (avg loss " + fmt1(h.avgLossPercent) + "%, peak " + h.peakMeasuredKbps + " kbps): up from " + h.level
					}
				}
				AutoVerdict.NEUTRAL ->
				{
					kbps = h.level
					why = "last session was fine but did not prove more headroom (loss " + fmt1(h.avgLossPercent) + "%, peak " + h.peakMeasuredKbps + " of " + h.level + " kbps): keeping " + h.level
				}
				AutoVerdict.TOO_SHORT ->
				{
					kbps = h.level
					why = "last session was too short to judge (" + h.durationSec + " s): keeping " + h.level
				}
			}
		}
		// never step up when the previous session lost more than 20 frames per minute
		if(i.away && h != null && h.lostFramesPerMin > 20.0 && kbps > h.level)
		{
			kbps = h.level
			why += "; held at " + h.level + " because the last session lost " + fmt1(h.lostFramesPerMin) + " frames/min (over 20)"
		}
		// the console's own target_bitrate fell below the request in the previous away session: do not ask for more than it
		if(i.away && i.consoleTargetKbps > 0 && h != null && i.consoleTargetKbps < h.level && kbps > i.consoleTargetKbps)
		{
			kbps = max(MIN_KBPS, round500(i.consoleTargetKbps))
			why += "; clamped to the console target_bitrate of the last session (" + i.consoleTargetKbps + " kbps)"
		}
		// Clean short/low-demand history must not pin Auto to a stale 2000 kbps request (then the 1080p floor).
		if(h != null && uninformativeCleanHistory(h) && h.level < first && kbps < first)
		{
			kbps = first
			why = "previous " + h.level + " kbps history is uninformative (duration " + h.durationSec +
				" s, requested " + h.level + " kbps, received peak " + h.peakMeasuredKbps +
				" kbps, avg loss " + fmt1(h.avgLossPercent) + "%): using the current-link start " + first
		}
		// A previous sustained, high-demand LAN session with high measured RTT can
		// indicate queue buildup even with little loss. Leave bounded headroom on
		// the next automatic launch; unknown RTT or quiet video is not evidence.
		if(!i.qualityPriority && h != null && h.durationSec >= 60 && h.rttMs >= 40 &&
			h.peakMeasuredKbps >= h.level * 7 / 10 && h.avgLossPercent < 2.0 && h.lostFramesPerMin < 30.0) {
			val latencyBudget = round500(h.level * 85 / 100)
			if(kbps > latencyBudget) {
				kbps = latencyBudget
				why += "; bounded LAN latency headroom after measured " + h.rttMs + " ms RTT"
			}
		}
		// The launch request is fixed by the protocol. Learn from a sustained, high-demand
		// LAN session instead of treating scene-limited payload as congestion.
		if(!i.qualityPriority && i.lanRttTargetMs > 0 && h != null && h.durationSec >= 60 &&
			h.rttMs >= i.lanRttTargetMs * 3 && h.peakMeasuredKbps >= h.level * 7 / 10 &&
			h.avgLossPercent < 2.0 && h.lostFramesPerMin < 30.0 && h.level > floor * 2) {
			kbps = min(kbps, max(floor * 2, round500(h.level * 85 / 100)))
			why += "; latency-first LAN: bounded next-start reduction after ${h.rttMs} ms RTT"
		} else if(!i.qualityPriority && i.lanRttTargetMs > 0 && h != null && h.durationSec >= 60 &&
            h.rttMs > i.lanRttTargetMs && h.peakMeasuredKbps >= h.level * 7 / 10 &&
            h.avgLossPercent < 2.0 && h.lostFramesPerMin < 30.0) {
            // Modest RTT inflation: hold the last level, or make a small next-start
            // reduction at >=2x target. Never chase quiet scenes or cut below the established floor.
            val budget = if(h.rttMs >= i.lanRttTargetMs * 2 && h.level > floor * 2)
                max(floor * 2, round500(h.level * 95 / 100)) else h.level
            kbps = min(kbps, budget)
            why += "; latency-first LAN: bounded hold/headroom after ${h.rttMs} ms median RTT"
        } else if(!i.qualityPriority && i.lanRttTargetMs > 0 && h != null && h.durationSec >= 60 &&
            h.rttMs in 1..i.lanRttTargetMs && kbps > h.level && !uninformativeCleanHistory(h)) {
			kbps = min(kbps, h.level + 2000)
			why += "; latency-first LAN: gradual clean-path probe"
		}
        // A median can look healthy while repeated ACK delays occur under video demand.
        // Only train from fresh ACKs sampled alongside substantial delivered traffic.
        // Sparse tails hold the next request; sustained tails allow a single bounded cut.
        if(!i.qualityPriority && i.lanRttTargetMs > 0 && h != null && h.durationSec >= 60 &&
            h.loadedAckSamples >= 20 && h.loadedHighRttSamples >= 2 &&
            h.loadedHighRttSamples <= h.loadedAckSamples) {
            val fraction = h.loadedHighRttSamples.toDouble() / h.loadedAckSamples
            val budget = if(fraction >= 0.10 && h.level > floor * 2)
                max(floor * 2, round500(h.level * 95 / 100)) else h.level
            kbps = min(kbps, budget)
            why += "; latency-first LAN: loaded ACK tail ${h.loadedHighRttSamples}/${h.loadedAckSamples} >=12 ms"
        }
        val unclamped = kbps
		kbps = min(max(kbps, floor), maxAllowed)
		if(kbps != unclamped)
			why += "; limited to " + kbps + " by " + (if(unclamped > maxAllowed) "the link/away ceiling" else "the floor")
		return AutoDecision(round500(kbps).coerceIn(MIN_KBPS, MAX_KBPS), why + " [link: " + linkText + ", ceiling " + ceiling + ", local]")
	}

	fun round500(v: Int) = ((v + 250) / 500) * 500

	private fun fmt1(v: Double) = String.format(java.util.Locale.US, "%.1f", v)
}

/** Aggregates the 5-second samples of one session into the numbers stored for the next Auto decision. */
class SessionQualityAccumulator(val requestedKbps: Int, startMs: Long)
{
	private val startMs = startMs
	private var lastMs = startMs
	var samples = 0
	private var lossSum = 0.0
	var maxLoss = 0.0
	private var kbpsSum = 0.0
	private var kbpsSamples = 0
	var peakKbps = 0
	private var lostFramesFirst = -1L
	private var lostFramesLast = 0L
	var rttMs = 0
	private val recentRtt = java.util.ArrayDeque<Double>()
    private var loadedAckSamples = 0
    private var loadedHighRttSamples = 0

	private val goodKbps = ArrayList<Double>()
	private var prevLostTotal = -1L
	var fecFailed = 0

	/** NIXANI v39: 90th percentile of the delivered bitrate of the good 5 s periods (loss under 1 %, at most 1 lost frame in the period). */
	val goodP90Kbps: Int
		get()
		{
			if(goodKbps.isEmpty())
				return 0
			val sorted = goodKbps.sorted()
			val idx = Math.ceil(0.9 * sorted.size).toInt().coerceIn(1, sorted.size) - 1
			return sorted[idx].toInt()
		}
	val goodPeriods get() = goodKbps.size

	fun add(timeMs: Long, lossPercent: Double, measuredKbps: Double?, framesLostTotal: Long, rtt: Double?)
	{
		val lostInPeriod = if(prevLostTotal >= 0) framesLostTotal - prevLostTotal else 0L
		prevLostTotal = framesLostTotal
		if(measuredKbps != null && measuredKbps > 0 && lossPercent < 1.0 && lostInPeriod <= 1)
			goodKbps.add(measuredKbps)
		samples++
		lastMs = timeMs
		lossSum += lossPercent
		if(lossPercent > maxLoss) maxLoss = lossPercent
		if(measuredKbps != null)
		{
			kbpsSum += measuredKbps
			kbpsSamples++
			if(measuredKbps > peakKbps) peakKbps = measuredKbps.toInt()
		}
		if(lostFramesFirst < 0) lostFramesFirst = framesLostTotal
		lostFramesLast = framesLostTotal
		// Bounded median of genuine recent ACKs for next-session learning.
		if(rtt != null && rtt.isFinite() && rtt > 0) {
			if(measuredKbps != null && measuredKbps >= requestedKbps * 0.70) {
                loadedAckSamples++
                if(rtt >= 12.0) loadedHighRttSamples++
            }
            recentRtt.addLast(rtt)
			if(recentRtt.size > 120) recentRtt.removeFirst()
			val sorted = recentRtt.sorted()
			rttMs = ((sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2.0).roundToInt().coerceAtLeast(1)
		}
	}

	val durationSec get() = ((lastMs - startMs) / 1000).toInt()
	val avgLoss get() = if(samples > 0) lossSum / samples else 0.0
	val avgKbps get() = if(kbpsSamples > 0) (kbpsSum / kbpsSamples).toInt() else 0
	val lostFrames get() = if(lostFramesFirst >= 0) (lostFramesLast - lostFramesFirst).coerceAtLeast(0) else 0L
	val lostPerMin get() = if(durationSec > 0) lostFrames * 60.0 / durationSec else 0.0

	fun toHistory() = AutoHistory(requestedKbps, durationSec, avgLoss, lostPerMin, peakKbps, rttMs, loadedAckSamples, loadedHighRttSamples)
}

/** Diagnostic path estimate; only genuine congestion is sent to the console. */
class LivePathEstimate(private val launchKbps: Int) {
	var estimateKbps = launchKbps.coerceAtLeast(BitrateAutoLogic.MIN_KBPS)
		private set
	private var clean = 0
	private var quietClean = 0
	private var lossyStreak = 0
	private var baselineRttMs: Double? = null
	private var inflatedRttSamples = 0
	private var rttHoldIntervals = 0
	private var missingAckIntervals = 0
	private var pathLimit = launchKbps.coerceAtLeast(BitrateAutoLogic.MIN_KBPS)
	private val floorKbps get() = min(pathLimit, BitrateAutoLogic.MIN_KBPS)
	fun reset(learnedKbps: Int? = null) {
		estimateKbps = (learnedKbps ?: launchKbps).coerceIn(floorKbps, pathLimit)
		clean = 0
		quietClean = 0
		lossyStreak = 0
		lastCutAtMs = Long.MIN_VALUE / 4
		baselineRttMs = null
		inflatedRttSamples = 0
		rttHoldIntervals = 0
		missingAckIntervals = 0
	}
	fun handover(learnedKbps: Int?, pathCap: Int? = null, identifiedPath: Boolean = false) {
		// Unknown paths retain the conservative prior estimate; identified paths reuse their own history.
		pathLimit = min(launchKbps.coerceAtLeast(BitrateAutoLogic.MIN_KBPS), (pathCap ?: launchKbps).coerceAtLeast(BitrateAutoLogic.MIN_KBPS))
		reset(learnedKbps ?: if(identifiedPath) launchKbps else estimateKbps)
	}
	private var lastCutAtMs = Long.MIN_VALUE / 4
	fun update(loss: Double, lostFps: Double, fecFailed: Boolean, receivedKbps: Double?, liveRttMs: Double? = null, consoleTargetKbps: Long? = null, nowMs: Long? = null): Int {
		// Compare fresh ACK samples with the path's observed minimum. RTT alone
		// can reflect console scheduling, so it only gates upward probing.
		if(liveRttMs != null && liveRttMs.isFinite() && liveRttMs > 0) {
			val base = min(baselineRttMs ?: liveRttMs, liveRttMs)
			baselineRttMs = base
			inflatedRttSamples = if(liveRttMs > max(base * 2.0, base + 8.0)) inflatedRttSamples + 1 else 0
			rttHoldIntervals = if(inflatedRttSamples > 0) 5 else 0
			missingAckIntervals = 0
		} else if(baselineRttMs != null) {
			missingAckIntervals++
		} // A missing ACK is never an RTT measurement.
		val rttFlat = liveRttMs != null && baselineRttMs != null &&
			liveRttMs <= max(baselineRttMs!! * 1.25, baselineRttMs!! + 8.0)
		val lossSeen = loss >= 1.0 || lostFps >= 1.0 || fecFailed
		// Burst loss with a flat RTT is network loss. Do not keep cutting the advisory.
		val congested = lossSeen && !rttFlat
		if(lossSeen && rttFlat) {
			clean = 0
			quietClean = 0
			lossyStreak = 0
		} else if(congested) {
			clean = 0
			quietClean = 0
			lossyStreak++
			// Bursts inside one 10 s window are one advisory cut. A later window may cut again.
			val grouped = nowMs != null && lastCutAtMs != Long.MIN_VALUE / 4 && nowMs - lastCutAtMs < 10_000L
			if(!grouped) {
				// A single brief burst must not slash 35% and trap the session at 1 Mbps.
				// Isolated FEC-only noise stays a 5% nudge. Sustained loss can step down faster.
				val severe = loss >= 15.0 || lostFps >= 8.0
				val factor = when {
					fecFailed && loss < 1.0 && lostFps < 1.0 -> 0.95
					lossyStreak == 1 && !severe -> 0.90
					severe || lossyStreak >= 3 -> 0.80
					else -> 0.85
				}
				val floor = if(launchKbps >= 5000) max(floorKbps, 5000) else floorKbps
				estimateKbps = (estimateKbps * factor).toInt().coerceAtLeast(floor)
				if(nowMs != null) lastCutAtMs = nowMs
			}
		} else if(rttHoldIntervals > 0 && inflatedRttSamples > 0) {
			// Fresh inflated RTT still gates fast recovery. Missing ACK is not loss.
			if(liveRttMs == null && loss < 0.5 && lostFps < 0.5)
				rttHoldIntervals--
			clean = 0
			quietClean = 0
			lossyStreak = 0
		} else if(loss < 0.5 && lostFps < 0.5) {
			// Quiet / static HEVC VBR can legitimately deliver well under the request.
			// Recover from a clean path even when received_kbps is low or ACK RTT is absent.
			lossyStreak = 0
			quietClean++
			val payloadPresent = receivedKbps != null && receivedKbps > 0
			val consoleLimited = consoleTargetKbps != null && consoleTargetKbps > 0 && consoleTargetKbps < estimateKbps * 0.85
			clean = if(inflatedRttSamples == 0 && !consoleLimited && payloadPresent && receivedKbps!! >= estimateKbps * 0.7) clean + 1 else 0
			val rttHealthy = liveRttMs != null && baselineRttMs != null &&
				liveRttMs <= max(baselineRttMs!! * 1.5, baselineRttMs!! + 5.0)
			val quietThreshold = when {
				rttHealthy && consoleTargetKbps != null && consoleTargetKbps >= estimateKbps && !consoleLimited ->
					if(estimateKbps <= 4000 && consoleTargetKbps >= estimateKbps * 1.25) 4 else 6
				missingAckIntervals >= 3 -> 6
				else -> 5
			}
			if(clean >= 2 || quietClean >= quietThreshold) {
				val step = if(clean >= 4) max(500, estimateKbps / 8) else max(500, estimateKbps / 10)
				estimateKbps = (estimateKbps + step).coerceAtMost(pathLimit)
				clean = 0
				quietClean = 0
			}
		} else { clean = 0; quietClean = 0; lossyStreak = 0 }
		return estimateKbps
	}
}

