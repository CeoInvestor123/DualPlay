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
	val lanRttTargetMs: Int = 0,
    val deviceClass: StreamDeviceClass = StreamDeviceClass.UNKNOWN,
    val thermalLevel: ThermalLevel = ThermalLevel.UNKNOWN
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
    val loadedHighRttSamples: Int = 0,
    val localProbeReady: Boolean = false,
    val probeNetworkHandle: Long? = null,
    val thermalPeakCode: Int = -1,
    val thermalMonitored: Boolean = false,
    val processingPressure: Boolean = false,
    val awayVerifiedKbps: Int = 0, // only a sustained, clean, same-path delivered-payload test can set this
    val awayBadVerdict: Boolean = false,
    val awaySafeKbps: Int = 0
)

data class AutoDecision(val kbps: Int, val reason: String)

enum class AutoVerdict { GOOD, BAD, NEUTRAL, TOO_SHORT }

object BitrateAutoLogic
{
	const val MIN_KBPS = 2000
	const val MAX_KBPS = 100000
	const val STANDARD_LOCAL_KBPS = 20000
	const val CLEAN_LOCAL_5GHZ_FLOOR_KBPS = 10000
	const val LOCAL_PROBE_STEP_KBPS = 2000

    // Explicit manual selection takes precedence over a pending one-shot tune.
    fun pendingAutoTune(manual: Int?, queued: Int?): Int? = queued?.takeIf { manual == null && it >= MIN_KBPS }

    fun manualRequestKbps(requested: Int, pathCap: Int): Int =
        minOf(requested.coerceIn(MIN_KBPS, MAX_KBPS), pathCap.coerceIn(MIN_KBPS, MAX_KBPS))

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
		if(away && h.durationSec >= 10 && (h.awayBadVerdict || h.avgLossPercent >= 2.0 || h.lostFramesPerMin > 20.0))
            return AutoVerdict.BAD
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
	const val AWAY_UNPROVEN_CAP_KBPS = 10000
	const val AWAY_PROBE_STEP_KBPS = 1000
	const val AWAY_MIN_KBPS = MIN_KBPS
	const val AWAY_MAX_KBPS = 30000
	const val AWAY_STEP_UP_KBPS = 2500

	// A bounded next-launch experiment, not measured capacity. Larger step at very low requests.
	private fun quietProbe(requested: Int) = (requested + if(requested < 4000) 2000 else 1000).coerceIn(AWAY_MIN_KBPS, AWAY_MAX_KBPS)

    fun shouldStoreAwayHistory(previous: AutoHistory?, next: AutoHistory): Boolean {
        if(next.durationSec < 10) return false
        val outcome = verdict(next, true)
        if(outcome == AutoVerdict.BAD) return true
        if(previous != null && verdict(previous, true) == AutoVerdict.BAD)
            return outcome == AutoVerdict.GOOD && !next.processingPressure && next.thermalPeakCode < ThermalLevel.MODERATE.code
        return previous == null || next.durationSec >= 45
    }

    /** Legacy learned estimates, a strong radio and a flat RTT do not prove WAN headroom. */
    fun awayEvidenceCap(i: AutoInputs): Int {
        val bad = i.history?.takeIf { verdict(it, true) == AutoVerdict.BAD && (it.level > MIN_KBPS || it.awayBadVerdict) }
        if(bad != null) return (bad.awaySafeKbps.takeIf { it > 0 } ?: (bad.level * (if(bad.lostFramesPerMin > 60 || bad.avgLossPercent >= 10) .6 else .8)).toInt()).coerceIn(AWAY_MIN_KBPS, AWAY_UNPROVEN_CAP_KBPS)
        val verified = i.history?.takeIf {
            it.awayVerifiedKbps in AWAY_UNPROVEN_CAP_KBPS..AWAY_MAX_KBPS &&
                it.awayVerifiedKbps <= it.level && it.durationSec >= 90 &&
                it.avgLossPercent < 0.5 && it.lostFramesPerMin < 5.0 && it.rttMs in 1..99 &&
                !it.processingPressure && it.thermalPeakCode < ThermalLevel.MODERATE.code
        }?.awayVerifiedKbps ?: 0
        return if(verified > 0) (verified + AWAY_PROBE_STEP_KBPS).coerceAtMost(AWAY_MAX_KBPS)
            else AWAY_UNPROVEN_CAP_KBPS
    }

    fun awayVerifiedRate(h: AutoHistory, p90GoodKbps: Int, goodPeriods: Int, maxLoss: Double, fecFailed: Int): Int =
        if(h.durationSec >= 90 && goodPeriods >= 60 && maxLoss < 2.0 && fecFailed == 0 &&
            h.avgLossPercent < 0.5 && h.lostFramesPerMin < 5.0 && h.rttMs in 1..99 &&
            !h.processingPressure && h.thermalPeakCode < ThermalLevel.MODERATE.code &&
            h.level in AWAY_UNPROVEN_CAP_KBPS..AWAY_MAX_KBPS && p90GoodKbps >= h.level * 0.8)
            h.level else 0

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
		val evidenceCap = awayEvidenceCap(i)
		val effectiveCap = minOf(autoThermalCap(i), evidenceCap, if(uploadCap > 0) min(pathCap, uploadCap) else pathCap)
		kbps = kbps.coerceIn(min(AWAY_MIN_KBPS, effectiveCap), effectiveCap)
		val lossHistory = h != null && (h.avgLossPercent >= 1.0 || h.lostFramesPerMin >= 10.0)
		val lossTracksBitrate = h != null && h.avgLossPercent >= 1.0 && h.rttMs >= 40
		if(i.height >= 1080 && lossHistory && kbps < 5000 && effectiveCap >= 5000 && !lossTracksBitrate)
		{
			kbps = 5000
			why += "; 1080p floor 5000 kbps because loss did not track a lower bitrate"
		}
		why += "; Away evidence cap " + evidenceCap + " kbps (no higher launch without sustained clean delivered demand); current path cap " + effectiveCap + " kbps"
		return AutoDecision(kbps, why + " [away, home upload " + (if(uploadCap > 0) String.format(java.util.Locale.US, "%.1f", i.homeUploadMbps) + " Mbps -> cap " + uploadCap + " kbps" else "not set") + "]")
	}

	/**
	 * NIXANI v39: the estimate stored after an away session. Clean session with demonstrated demand: increase cautiously, but it may
	 * rise by at most 2.5 Mbps over the requested rate and only after a clean session. Congested sessions of at least 10 seconds
	 * reduce the next request, more sharply for severe loss. Otherwise the estimate stays at the requested rate.
	 */
	fun learnAway(requestedKbps: Int, p90GoodKbps: Int, lostPerMin: Double, fecFailed: Int, verdict: AutoVerdict, durationSec: Int, cleanQuiet: Boolean = false, maxLoss: Double = 0.0, rttMs: Int = 0): Pair<Int, String>
	{
		val bad = lostPerMin > 20.0 || fecFailed >= 5 || verdict == AutoVerdict.BAD || maxLoss >= 10.0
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
		if(bad) next = minOf(next, AWAY_UNPROVEN_CAP_KBPS) // loss is a veto even when the RTT is flat
		next = next.coerceIn(AWAY_MIN_KBPS, AWAY_MAX_KBPS)
		return Pair(next, why + "; learned " + next + " kbps (range " + AWAY_MIN_KBPS + "-" + AWAY_MAX_KBPS + ")")
	}

    /** Invalid/old history is not capacity evidence. Local only: the WAN policy is unchanged. */
    private fun validLocalHistory(h: AutoHistory?): AutoHistory? = h?.takeIf {
        it.level in MIN_KBPS..MAX_KBPS && it.durationSec > 0 &&
            it.avgLossPercent.isFinite() && it.avgLossPercent in 0.0..100.0 &&
            it.lostFramesPerMin.isFinite() && it.lostFramesPerMin >= 0.0 &&
            it.peakMeasuredKbps >= 0 && it.rttMs >= 0
    }

    private fun canProbeLocal(h: AutoHistory?): Boolean = h != null &&
        h.localProbeReady && h.durationSec >= 120 && h.loadedAckSamples >= 60 &&
        h.loadedHighRttSamples == 0 && h.rttMs in 1..3 &&
        h.avgLossPercent < 0.5 && h.lostFramesPerMin < 5.0 &&
        h.peakMeasuredKbps >= h.level * 7 / 10

    /** Gate higher-rate evidence to a matching active network; keep lower-rate history as a hint. */
    fun localHistoryForNetwork(history: AutoHistory?, networkHandle: Long?, hasNetworkIdentity: Boolean): AutoHistory? =
        history?.let {
            if(hasNetworkIdentity && networkHandle != null && it.probeNetworkHandle == networkHandle) it
            else it.copy(localProbeReady = false, thermalMonitored = false)
        }

    /** A launch request, not a guaranteed delivered payload or a capacity measurement.
     * Missing history gets a bounded initial probe; real loss/assembly impairment and an
     * explicit expert ceiling retain precedence. Unknown-band, away and 2.4 GHz are unchanged. */
    fun highBandLocalWifi(i: AutoInputs): Boolean {
        val freq = i.freqMhz ?: 0
        return !i.away && i.transport == AutoTransport.WIFI && (freq in 4900..5900 || freq in 5925..7125)
    }

    fun cleanLocalWifiFloor(i: AutoInputs): Int {
        if(!highBandLocalWifi(i)) return 0
        val h = validLocalHistory(i.history)
        if(h != null && (h.avgLossPercent > 0.0 || h.lostFramesPerMin >= 30.0)) return 0
        return CLEAN_LOCAL_5GHZ_FLOOR_KBPS
    }

    fun localAutoRequest(i: AutoInputs, candidate: Int): Int {
        val cap = localLaunchLimit(i)
        return candidate.coerceIn(max(MIN_KBPS, min(cleanLocalWifiFloor(i), cap)), cap)
    }

    /** Previous heat is a reason to turn down the next launch, not proof of network congestion. */
    fun autoThermalCap(i: AutoInputs): Int {
        val peak = i.history?.takeIf { it.thermalMonitored }?.let { ThermalLevel.fromCode(it.thermalPeakCode) }
        val recentHot = peak?.takeIf { it.code >= ThermalLevel.MODERATE.code } ?: ThermalLevel.NORMAL
        return minOf(ThermalPolicy.capKbps(i.thermalLevel, i.deviceClass),
            ThermalPolicy.capKbps(recentHot, i.deviceClass),
            if(i.history?.processingPressure == true) 20000 else MAX_KBPS)
    }

    /** Raise only after ten minutes of demonstrated demand and a cool, identified network.
     * Quiet video may hold an earned budget but cannot establish additional headroom. */
    private fun higherQualityBudget(i: AutoInputs, h: AutoHistory?): Int? {
        if(!i.qualityPriority || i.away || i.height < 1080 || i.fps < 50 ||
            i.thermalLevel != ThermalLevel.NORMAL || h == null || !h.thermalMonitored ||
            h.thermalPeakCode != ThermalLevel.NORMAL.code || h.processingPressure || h.level < 30000) return null
        val strong = i.transport == AutoTransport.ETHERNET || highBandLocalWifi(i) &&
            (credibleWifiLinkMbps(i.linkMbps, i.rssi, i.freqMhz) ?: 0) >= 600 && (i.rssi ?: -127) >= -60
        if(!strong || h.avgLossPercent >= 0.5 || h.lostFramesPerMin >= 5.0 ||
            h.rttMs !in 1..3 || h.loadedHighRttSamples > 0) return null
        val ceiling = ThermalPolicy.qualityCeiling(i.deviceClass)
        if(h.durationSec >= 600 && canProbeLocal(h)) return min(ceiling, h.level + 5000)
        if(h.level > 30000 && h.durationSec >= 120) return min(ceiling, h.level)
        return null
    }

    /** Absolute local Auto launch ceiling, including the explicit, evidence-gated quality mode.
     * Standard Auto remains capped at 20 Mbps; high-band local quality priority has a 30 Mbps budget.
     */
    fun localLaunchLimit(i: AutoInputs): Int {
        val h = validLocalHistory(i.history)
        val expanded = higherQualityBudget(i, h)
        val base = expanded ?: ceilingKbps(i.width, i.height, i.fps)
        val link = linkCapKbps(i, base).first
        val strong = expanded ?: localCeilingKbps(i.width, i.height, i.fps)
        val path = if(highBandLocalWifi(i)) link else if(link >= base) strong else link
        // On identified local 5/6 GHz, quality priority allows a bounded 30 Mbps
        // launch budget (still resolution/link/expert capped), not a throughput claim.
        val budget = expanded ?: if(highBandLocalWifi(i)) {
            if(i.qualityPriority) 30000 else STANDARD_LOCAL_KBPS
        } else if(i.qualityPriority && canProbeLocal(h))
            min(30000, max(STANDARD_LOCAL_KBPS, h!!.level + LOCAL_PROBE_STEP_KBPS))
        else STANDARD_LOCAL_KBPS
        return minOf(30000, max(path, cleanLocalWifiFloor(i)), budget, i.userCapKbps.takeIf { it > 0 } ?: MAX_KBPS, autoThermalCap(i)).coerceAtLeast(MIN_KBPS)
    }

    /** Ceiling-first bounded startup: VBR payload cannot establish a capacity ceiling.
     * Only actual significant loss/assembly loss or sustained high RTT justify a cut.
     * The previous request constrains a reduction, never a clean next launch.
     * RTT is the recent unique ACK median, not a single peak or a kernel timestamp.
     */
    private fun decideHighBandLocal(i: AutoInputs): AutoDecision {
        val cap = localLaunchLimit(i)
        val h = validLocalHistory(i.history)
        val previous = h?.level?.coerceAtMost(cap) ?: cap
        val target = i.lanRttTargetMs.takeIf { it > 0 } ?: 3
        val hasLoss = h != null && (h.avgLossPercent >= 0.5 || h.lostFramesPerMin >= 5.0)
        val sustainedMedian = h != null && h.durationSec >= 60 && h.rttMs >= max(8, target * 3)
        val sustainedTail = h != null && h.durationSec >= 60 && h.loadedAckSamples >= 20 &&
            h.loadedHighRttSamples in 3..h.loadedAckSamples &&
            h.loadedHighRttSamples.toDouble() / h.loadedAckSamples >= 0.10
        val recovering = h != null && h.thermalMonitored && h.level >= CLEAN_LOCAL_5GHZ_FLOOR_KBPS &&
            h.level < cap && !uninformativeCleanHistory(h)
        val candidate = when {
            hasLoss -> round500(previous * 3 / 4)
            sustainedMedian || sustainedTail -> round500(previous * 85 / 100)
            recovering && higherQualityBudget(i, h) == null -> if(canProbeLocal(h)) min(cap, previous + LOCAL_PROBE_STEP_KBPS) else previous
            else -> cap
        }
        val why = when {
            hasLoss -> "measured packet/assembly loss: next launch reduction from $previous kbps"
            sustainedMedian || sustainedTail -> "sustained high ACK RTT: median ${h?.rttMs} ms; loaded tail ${h?.loadedHighRttSamples}/${h?.loadedAckSamples}; next launch reduction from $previous kbps"
            recovering && higherQualityBudget(i, h) == null -> "bounded recovery from previous loaded request; fresh clean ACK evidence required to increase"
            higherQualityBudget(i, h) != null -> "cool loaded history: thermally gated quality budget $cap kbps"
            h == null -> "local 5/6 GHz bounded ceiling-first launch (no valid history, capacity unproven)"
            else -> "local 5/6 GHz bounded ceiling-first launch: previous request ${h.level} kbps; requested ${h.level} kbps, received peak ${h.peakMeasuredKbps} kbps (VBR demand is uninformative for capacity); no significant congestion evidence; discard low prior hold"
        }
        val rate = localAutoRequest(i, candidate)
        return AutoDecision(rate, "$why; next launch request $rate kbps; local ceiling $cap kbps; protected local floor ${min(cleanLocalWifiFloor(i), cap)} kbps; console controls actual variable bitrate")
    }

    fun decide(i: AutoInputs): AutoDecision
    {
        if(i.away) return decideAway(i)
        if(highBandLocalWifi(i)) return decideHighBandLocal(i)
        val base = ceilingKbps(i.width, i.height, i.fps)
        val linkText = linkCapKbps(i, base).second
        val maxAllowed = localLaunchLimit(i)
        val floor = min(floorKbps(i.width, i.height, i.fps), maxAllowed)
        // Strong 1080p60 starts at 20 Mbps, not five-sixths of the 45 Mbps probe ceiling.
        val first = min(maxAllowed, min(STANDARD_LOCAL_KBPS, round500(localCeilingKbps(i.width, i.height, i.fps) * 5 / 6)))
        val h = validLocalHistory(i.history)
        var kbps = first
        var why = "conservative local start (no valid history)"
        if(h != null) {
            kbps = h.level
            why = "previous request ${h.level} kbps; hold without sustained fresh evidence"
            if(verdict(h, false) == AutoVerdict.BAD || h.avgLossPercent > 2.0 || h.lostFramesPerMin > 30.0) {
                kbps = round500(h.level * 3 / 4)
                why = "previous session had loss; bounded next-start reduction from ${h.level}"
            } else if(h.level <= MIN_KBPS && uninformativeCleanHistory(h)) {
                // Restore the normal conservative start only for a floor trap, not for a
                // legitimate lower learned rate or as proof that quiet video has headroom.
                kbps = first
                why = "previous history is uninformative (requested ${h.level} kbps, received peak ${h.peakMeasuredKbps} kbps); using conservative local start ${first}"
            } else if(canProbeLocal(h)) {
                kbps = higherQualityBudget(i, h) ?: (h.level + LOCAL_PROBE_STEP_KBPS)
                why = "sustained clean loaded ACK evidence; bounded next-session probe"
            }
            // LAN queue buildup: reduce on loaded RTT inflation even in quality mode.
            val target = i.lanRttTargetMs.takeIf { it > 0 } ?: 3
            if(h.durationSec >= 60 && h.peakMeasuredKbps >= h.level * 7 / 10 &&
                h.avgLossPercent < 2.0 && h.lostFramesPerMin < 30.0) {
                if(h.rttMs >= max(6, target * 3) && h.level > floor * 2) {
                    kbps = min(kbps, max(floor * 2, round500(h.level * 85 / 100)))
                    why += "; latency headroom after ${h.rttMs} ms RTT"
                } else if(h.rttMs > target) {
                    val limit = if(h.rttMs >= target * 2 && h.level > floor * 2)
                        max(floor * 2, round500(h.level * 95 / 100)) else h.level
                    kbps = min(kbps, limit)
                    why += "; loaded RTT hold/headroom"
                }
            }
            if(h.durationSec >= 60 && h.loadedAckSamples >= 20 && h.loadedHighRttSamples >= 2 &&
                h.loadedHighRttSamples <= h.loadedAckSamples) {
                val fraction = h.loadedHighRttSamples.toDouble() / h.loadedAckSamples
                val budget = if(fraction >= 0.10 && h.level > floor * 2)
                    max(floor * 2, round500(h.level * 95 / 100)) else h.level
                kbps = min(kbps, budget)
                why += "; loaded ACK tail ${h.loadedHighRttSamples}/${h.loadedAckSamples} >=12 ms"
            }
        }
        val rate = localAutoRequest(i, round500(kbps))
        val protectedFloor = cleanLocalWifiFloor(i)
        if(protectedFloor > 0) why += "; clean local 5 GHz request floor ${min(protectedFloor, maxAllowed)} kbps" +
            (if(maxAllowed < protectedFloor) " (explicit expert ceiling)" else "") +
            (if(rate > kbps) "; raised low candidate $kbps kbps" else "")
        return AutoDecision(rate, why + "; next launch request [link: " + linkText +
            ", local ceiling " + maxAllowed + " kbps]")
    }

	fun round500(v: Int) = ((v + 250) / 500) * 500

	private fun fmt1(v: Double) = String.format(java.util.Locale.US, "%.1f", v)
}

/** Aggregates the 5-second samples of one session into the numbers stored for the next Auto decision. */
/** JNI publishes a cumulative ACK observation counter and monotonic timestamp.
 * A poll can represent only the newest ACK, not every ACK since the last poll. */
internal class AckSampleGate {
    private var lastCount = 0L
    private var lastTimestamp = 0L
    fun observe(rttUs: Long, count: Long?, timestamp: Long?): Boolean {
        val c = count ?: 0L
        val at = timestamp ?: 0L
        val fresh = if(count != null) c > 0L && c != lastCount else at > 0L && at != lastTimestamp
        // Consume even an unavailable sample so a later repeat cannot become evidence.
        lastCount = c
        lastTimestamp = at
        return fresh && rttUs > 0L
    }
}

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
    var freshAckCount = 0
        private set
    var sampledAckPeakMs: Double? = null
        private set
    var recentAckMedianMs: Double? = null
        private set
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
			freshAckCount++
            sampledAckPeakMs = maxOf(sampledAckPeakMs ?: rtt, rtt)
            val median = (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2.0
            recentAckMedianMs = median
            rttMs = median.roundToInt().coerceAtLeast(1)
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
class LivePathEstimate(private val launchKbps: Int, private val away: Boolean = false) {
	var estimateKbps = launchKbps.coerceAtLeast(BitrateAutoLogic.MIN_KBPS)
		private set
	private var awayBadSince: Long? = null
    private var awayGoodSince: Long? = null
    private var awayLastAt: Long? = null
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
        awayBadSince = null; awayGoodSince = null; awayLastAt = null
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
    private fun updateAway(loss: Double, lostFps: Double, fecFailed: Boolean, receivedKbps: Double?, rtt: Double?, now: Long?): Int {
        if(now == null) return estimateKbps
        if(awayLastAt?.let { now <= it || now - it > 2500 } == true) {
            awayBadSince = null; awayGoodSince = null
        }
        awayLastAt = now
        val validRtt = rtt?.takeIf { it.isFinite() && it > 0 }
        val baseRtt = baselineRttMs
        val highRtt = validRtt != null && (validRtt >= 100 || (baseRtt != null && validRtt > max(baseRtt + 25, baseRtt * 1.7)))
        if(validRtt != null && !highRtt) baselineRttMs = min(baseRtt ?: validRtt, validRtt)
        val rate = receivedKbps?.takeIf { it.isFinite() && it >= 500 }
        val bad = loss >= 1.0 || lostFps >= 1.0 || fecFailed || highRtt
        val good = loss < .5 && lostFps < .5 && !fecFailed && validRtt != null && !highRtt &&
            rate != null && rate >= estimateKbps * .65
        if(bad) {
            awayGoodSince = null
            if(awayBadSince == null) awayBadSince = now
            if(now - awayBadSince!! >= 2000) {
                val measured = rate?.let { (it * 1.2).toInt() } ?: (estimateKbps * .8).toInt()
                estimateKbps = minOf(measured, (estimateKbps * .9).toInt()).coerceIn(floorKbps, pathLimit)
                awayBadSince = now
            }
        } else {
            awayBadSince = null
            if(good) {
                if(awayGoodSince == null) awayGoodSince = now
                if(now - awayGoodSince!! >= 5000) {
                    estimateKbps = max(estimateKbps + 500, (estimateKbps * 1.2).toInt()).coerceAtMost(pathLimit)
                    awayGoodSince = now
                }
            } else awayGoodSince = null
        }
        return estimateKbps
    }
	fun update(loss: Double, lostFps: Double, fecFailed: Boolean, receivedKbps: Double?, liveRttMs: Double? = null, consoleTargetKbps: Long? = null, nowMs: Long? = null): Int {
		if(away) return updateAway(loss, lostFps, fecFailed, receivedKbps, liveRttMs, nowMs)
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

