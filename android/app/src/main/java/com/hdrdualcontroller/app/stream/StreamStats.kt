// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/**
 * NIXANI: status overlay. Turns the cumulative native counters (Session.getStreamStats) into per-second values.
 * Pure Kotlin, so the rate and stability rules are unit tested.
 */
data class StreamStatsSample(
	val timeMs: Long,
	val rttUs: Long,
	val videoBytes: Long,
	val framesAssembled: Long,
	val framesLost: Long,
	val framesSubmitted: Long,
	val framesDecoded: Long,
	val lossHundredths: Long,
	val packetsReceivedTotal: Long? = null,
	val packetsLostTotal: Long? = null,
	val decoderRejectsTotal: Long? = null,
	val lateRenderDropsTotal: Long? = null,
	val releaseFailuresTotal: Long? = null,
)

data class StreamRates(
	/** measured video bitrate in kbps, from received video bytes */
	val bitrateKbps: Double?,
	/** frames assembled by the video receiver per second */
	val receivedFps: Double?,
	/** codec pictures decoded per second, including intentionally discarded pictures */
	val decodedFps: Double?,
	/** frames lost by the video receiver per second */
	val lostFps: Double?,
	/** actual local rejects/discards/release failures when available; legacy backlog estimate otherwise */
	val decoderDroppedFps: Double?,
	/** packet loss in percent, last congestion-control interval */
	val lossPercent: Double,
	/** Fresh control ACK RTT in milliseconds (not end-to-end latency) */
	val rttMs: Double?,
)

enum class StreamStability { GOOD, FAIR, POOR }

object StreamStatsMath
{
	fun rates(prev: StreamStatsSample?, now: StreamStatsSample): StreamRates
	{
		// Aggregate every native feedback interval since the prior UI sample, not just the last 200 ms.
		val prevReceived = prev?.packetsReceivedTotal
		val prevLost = prev?.packetsLostTotal
		val receivedDelta = if(now.packetsReceivedTotal != null && prevReceived != null) now.packetsReceivedTotal - prevReceived else null
		val lostDelta = if(now.packetsLostTotal != null && prevLost != null) now.packetsLostTotal - prevLost else null
		val loss = if(receivedDelta != null && lostDelta != null && receivedDelta >= 0 && lostDelta >= 0 && (receivedDelta > 0 || lostDelta > 0))
			lostDelta.toDouble() * 100.0 / (receivedDelta.toDouble() + lostDelta.toDouble())
		else (now.lossHundredths / 100.0).coerceIn(0.0, 100.0)
		val rtt = if(now.rttUs > 0) now.rttUs / 1000.0 else null
		if(prev == null || now.timeMs <= prev.timeMs || now.videoBytes < prev.videoBytes)
			return StreamRates(null, null, null, null, null, loss, rtt)
		val dt = (now.timeMs - prev.timeMs) / 1000.0
		fun perSec(a: Long, b: Long) = (a - b).coerceAtLeast(0) / dt
		val submitted = perSec(now.framesSubmitted, prev.framesSubmitted)
		val decoded = perSec(now.framesDecoded, prev.framesDecoded)
		val currentDrops = listOf(now.decoderRejectsTotal, now.lateRenderDropsTotal, now.releaseFailuresTotal)
		val priorDrops = listOf(prev.decoderRejectsTotal, prev.lateRenderDropsTotal, prev.releaseFailuresTotal)
		val measuredDrops = if(currentDrops.all { it != null } && priorDrops.all { it != null })
			perSec(currentDrops.filterNotNull().sum(), priorDrops.filterNotNull().sum()) else null
		return StreamRates(
			bitrateKbps = (now.videoBytes - prev.videoBytes) * 8.0 / 1000.0 / dt,
			receivedFps = perSec(now.framesAssembled, prev.framesAssembled),
			decodedFps = decoded,
			lostFps = perSec(now.framesLost, prev.framesLost),
			decoderDroppedFps = measuredDrops ?: (submitted - decoded).coerceAtLeast(0.0),
			lossPercent = loss,
			rttMs = rtt,
		)
	}

	/**
	 * Good: loss under 1 % and fewer than 1 lost frame per second.
	 * Fair: loss under 5 % and fewer than 4 lost frames per second.
	 * Poor: otherwise. While not connected it is Poor.
	 */
	fun stability(connected: Boolean, lossPercent: Double, lostFps: Double?): StreamStability
	{
		if(!connected)
			return StreamStability.POOR
		val lost = lostFps ?: 0.0
		return when
		{
			lossPercent < 1.0 && lost < 1.0 -> StreamStability.GOOD
			lossPercent < 5.0 && lost < 4.0 -> StreamStability.FAIR
			else -> StreamStability.POOR
		}
	}
}
