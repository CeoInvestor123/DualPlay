// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamStatsMathTest
{
	private fun sample(t: Long, bytes: Long, assembled: Long, lost: Long, submitted: Long, decoded: Long, loss: Long = 0, rtt: Long = 1500) =
		StreamStatsSample(t, rtt, bytes, assembled, lost, submitted, decoded, loss)

	@Test fun firstSampleHasNoRates()
	{
		val r = StreamStatsMath.rates(null, sample(1000, 100, 10, 0, 10, 10, loss = 250))
		assertNull(r.bitrateKbps)
		assertNull(r.decodedFps)
		assertEquals(2.5, r.lossPercent, 1e-9)
		assertEquals(1.5, r.rttMs!!, 1e-9)
	}

	@Test fun ratesFromDeltasOverOneSecond()
	{
		val a = sample(1000, 1_000_000, 100, 0, 100, 100)
		val b = sample(2000, 1_500_000, 160, 2, 158, 155)
		val r = StreamStatsMath.rates(a, b)
		assertEquals(4000.0, r.bitrateKbps!!, 1e-6) // 500000 bytes * 8 / 1000
		assertEquals(60.0, r.receivedFps!!, 1e-6)
		assertEquals(55.0, r.decodedFps!!, 1e-6)
		assertEquals(2.0, r.lostFps!!, 1e-6)
		assertEquals(3.0, r.decoderDroppedFps!!, 1e-6)
	}

	@Test fun halfSecondIntervalIsScaled()
	{
		val a = sample(1000, 0, 0, 0, 0, 0)
		val b = sample(1500, 125_000, 30, 0, 30, 30)
		val r = StreamStatsMath.rates(a, b)
		assertEquals(2000.0, r.bitrateKbps!!, 1e-6)
		assertEquals(60.0, r.decodedFps!!, 1e-6)
	}

	@Test fun countersGoingBackwardsGiveNoRates()
	{
		val a = sample(1000, 5000, 10, 0, 10, 10)
		val b = sample(2000, 100, 1, 0, 1, 1) // new session
		assertNull(StreamStatsMath.rates(a, b).bitrateKbps)
	}

	@Test fun packetLossUsesAllIntervalsBetweenSamples()
	{
		val a = sample(1000, 1000, 10, 0, 10, 10).copy(packetsReceivedTotal = 100L, packetsLostTotal = 0L)
		val b = sample(2000, 2000, 60, 0, 60, 60).copy(packetsReceivedTotal = 190L, packetsLostTotal = 10L)
		assertEquals(10.0, StreamStatsMath.rates(a, b).lossPercent, 1e-9)
		assertEquals(0.0, StreamStatsMath.rates(b, b.copy(timeMs = 3000, packetsReceivedTotal = 0L, packetsLostTotal = 0L)).lossPercent, 1e-9)
	}

	@Test fun stabilityLevels()
	{
		assertEquals(StreamStability.GOOD, StreamStatsMath.stability(true, 0.0, 0.0))
		assertEquals(StreamStability.GOOD, StreamStatsMath.stability(true, 0.9, 0.5))
		assertEquals(StreamStability.FAIR, StreamStatsMath.stability(true, 2.0, 0.0))
		assertEquals(StreamStability.FAIR, StreamStatsMath.stability(true, 0.0, 2.0))
		assertEquals(StreamStability.POOR, StreamStatsMath.stability(true, 6.0, 0.0))
		assertEquals(StreamStability.POOR, StreamStatsMath.stability(true, 0.0, 5.0))
		assertEquals(StreamStability.POOR, StreamStatsMath.stability(false, 0.0, 0.0))
	}
}
