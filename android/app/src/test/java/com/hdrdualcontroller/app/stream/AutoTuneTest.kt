package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoTuneTest
{
	@Test fun refusesShortOrEmptyMeasurements()
	{
		assertNull(AutoTune.suggest(emptyList(), 15000, 50000, 12_000).suggestedKbps)
		val samples = List(8) { AutoTune.Sample(12000.0, 0.0, 8.0) }
		assertNull(AutoTune.suggest(samples, 15000, 50000, 4_000).suggestedKbps)
	}

	@Test fun suggestsFromMeasuredBitrateAndLoss()
	{
		val clean = List(8) { AutoTune.Sample(18000.0, 0.2, 6.0) }
		val cleanResult = AutoTune.suggest(clean, 20000, 50000, 12_000)
		assertEquals(18000, cleanResult.suggestedKbps)
		val lossy = List(8) { AutoTune.Sample(18000.0, 4.0, 6.0) }
		val lossyResult = AutoTune.suggest(lossy, 20000, 15000, 12_000)
		assertTrue(lossyResult.suggestedKbps!! <= 15000)
		assertTrue(lossyResult.message.contains("next session"))
	}

	@Test fun discoveryPacketMatchesChiakiSearchFormat()
	{
		val packet = String(NetworkCheck.discoveryPacket(true), Charsets.US_ASCII)
		assertEquals("SRCH * HTTP/1.1\ndevice-discovery-protocol-version:00030010\n", packet)
		assertTrue(NetworkCheck.Report(emptyList(), 0, 0).summary.startsWith("No console address"))
	}
}
