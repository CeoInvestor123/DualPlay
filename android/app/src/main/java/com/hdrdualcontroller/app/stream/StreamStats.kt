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
)

data class StreamRates(
	/** measured video bitrate in kbps, from received video bytes */
	val bitrateKbps: Double?,
	/** frames assembled by the video receiver per second */
	val receivedFps: Double?,
	/** frames decoded and shown per second */
	val decodedFps: Double?,
	/** frames lost by the video receiver per second */
	val lostFps: Double?,
	/** frames handed to the decoder but not decoded per second (decoder drops) */
	val decoderDroppedFps: Double?,
	/** packet loss in percent, last congestion-control interval */
	val lossPercent: Double,
	/** RTT in milliseconds (senkusha) */
	val rttMs: Double?,
)

enum class StreamStability { GOOD, FAIR, POOR }

object StreamStatsMath
{
	fun rates(prev: StreamStatsSample?, now: StreamStatsSample): StreamRates
	{
		val loss = now.lossHundredths / 100.0
		val rtt = if(now.rttUs > 0) now.rttUs / 1000.0 else null
		if(prev == null || now.timeMs <= prev.timeMs || now.videoBytes < prev.videoBytes)
			return StreamRates(null, null, null, null, null, loss, rtt)
		val dt = (now.timeMs - prev.timeMs) / 1000.0
		fun perSec(a: Long, b: Long) = (a - b).coerceAtLeast(0) / dt
		val submitted = perSec(now.framesSubmitted, prev.framesSubmitted)
		val decoded = perSec(now.framesDecoded, prev.framesDecoded)
		return StreamRates(
			bitrateKbps = (now.videoBytes - prev.videoBytes) * 8.0 / 1000.0 / dt,
			receivedFps = perSec(now.framesAssembled, prev.framesAssembled),
			decodedFps = decoded,
			lostFps = perSec(now.framesLost, prev.framesLost),
			decoderDroppedFps = (submitted - decoded).coerceAtLeast(0.0),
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
