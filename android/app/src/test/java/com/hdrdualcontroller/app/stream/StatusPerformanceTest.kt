// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusPerformanceTest
{
	private val labels = PerfLabels("?", "Auto", "Resolution: %1${'$'}s requested, %2${'$'}s received, %3${'$'}s decoded", "FPS: %1${'$'}s requested, %2${'$'}s decoded, %3${'$'}s received",
		"Bitrate: %1${'$'}s Mbps received, %2${'$'}s kbps requested%3${'$'}s", "RTT: %1${'$'}s ms (senkusha)", "Packet loss: %1${'$'}s%%, FEC recovered %2${'$'}s, FEC failed %3${'$'}s, lost frames %4${'$'}s",
		"Decode time: avg %1${'$'}s ms, p95 %2${'$'}s ms", "Display: %1${'$'}s Hz, audio buffer %2${'$'}s ms")

	private fun stats(auto: Boolean = true) = PerfStats(
		reqWidth = 1920, reqHeight = 1080, reqFps = 60, streamWidth = 1920, streamHeight = 1080, decodedWidth = 1920, decodedHeight = 1080,
		decodedFps = 59.8, receivedFps = 60.0, bitrateKbps = 18400.0, requestedKbps = 15000, bitrateAuto = auto, rttMs = 32.4, lossPercent = 0.1,
		fecRecovered = 3, fecFailed = 1, framesLost = 2, decodeAvgMs = 7.2, decodeP95Ms = 9.5, displayHz = 120.0, audioBufferMs = 42.3)

	@Test fun compactLineIsOneLine()
	{
		assertEquals("1080p60 · 18.4 Mbps · 32.4 ms · 0.1% · 7.2 ms", StatusPerformance.compactLine(stats(), "?"))
	}

	@Test fun compactLineKeepsDecimalPrecisionForLocalRtt()
	{
		assertEquals("1080p60 · 18.4 Mbps · 2.8 ms · 0.1% · 7.2 ms", StatusPerformance.compactLine(stats().copy(rttMs = 2.84), "?"))
	}

	@Test fun compactLineFallsBackToRequestedResolutionAndUnknowns()
	{
		val s = stats().copy(streamWidth = null, streamHeight = null, decodedWidth = null, decodedHeight = null, decodedFps = null, bitrateKbps = null, rttMs = null, lossPercent = null, decodeAvgMs = null)
		assertEquals("1080p60 · ? Mbps · ? ms · ?% · ? ms", StatusPerformance.compactLine(s, "?"))
	}

	@Test fun mediumHasSixLinesAndMarksAuto()
	{
		val lines = StatusPerformance.mediumLines(stats(), labels)
		assertEquals(6, lines.size)
		assertEquals("Resolution: 1920x1080 requested, 1920x1080 received, 1920x1080 decoded", lines[0])
		assertEquals("Bitrate: 18.40 Mbps received, 15000 kbps requested (Auto)", lines[2])
		assertEquals("RTT: 32.4 ms (senkusha)", lines[3])
		assertEquals("Packet loss: 0.1%, FEC recovered 3, FEC failed 1, lost frames 2", lines[4])
		assertTrue(StatusPerformance.mediumLines(stats(auto = false), labels)[2].endsWith("requested"))
	}

	@Test fun largeAddsDisplayAndAudio()
	{
		val lines = StatusPerformance.largeLines(stats(), labels)
		assertEquals(7, lines.size)
		assertEquals("Display: 120.0 Hz, audio buffer 42.3 ms", lines[6])
	}
}
