package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionReportStatsTest
{
	@Test fun longReportIgnoresMalformedAndNonFiniteTelemetry()
	{
		val rows = (1..600).map { n ->
			MutableList(30) { "" }.also {
				it[0] = (n * 1000).toString()
				it[3] = if(n % 3 == 0) "NaN" else "3.5"
				it[4] = if(n % 2 == 0) "Infinity" else "60.0"
				it[6] = if(n % 2 == 0) "invalid" else "5.0"
			}.joinToString(",")
		}
		val stats = SessionReportStats.fromCsv("PS5", 0L, 0L, rows, null, null)
		assertEquals(600000L, stats.durationMs)
		assertEquals(60.0, stats.avgFps!!, 0.001)
		assertEquals(3.5, stats.latencyAvgMs!!, 0.001)
		assertEquals(5.0, stats.decodeAvgMs!!, 0.001)
	}

	@Test fun missingRowsStayUnmeasured()
	{
		val stats = SessionReportStats.fromCsv("BLUE-LOCK", 0L, 1000L, emptyList(), null, null)
		assertNull(stats.avgFps)
		assertEquals("BLUE-LOCK", stats.consoleName)
	}

	@Test fun averagesMeasuredCsvRows()
	{
		val headerCols = PerformanceCsv.header.split(',').size
		fun row(fps: String, gap: String) = List(headerCols) { "" }.toMutableList().also {
			it[0] = "1000"; it[4] = fps; it[9] = gap; it[15] = "2"
		}.joinToString(",")
		val stats = SessionReportStats.fromCsv("BLUE-LOCK", 1L, 2000L, listOf(row("60", "16"), row("58", "80")), 1454, 1454)
		assertEquals(59.0, stats.avgFps!!, 0.01)
		assertEquals(listOf(1000L), stats.stutterTimesMs)
		assertEquals(1454, stats.mtuOut)
	}

	@Test fun flagsNetworkLossPeriodsFromCsv()
	{
		val headerCols = PerformanceCsv.header.split(',').size
		fun row(elapsed: String, loss: String) = List(headerCols) { "" }.toMutableList().also {
			it[0] = elapsed; it[2] = loss
		}.joinToString(",")
		val stats = SessionReportStats.fromCsv("BLUE-LOCK", 0L, 4000L, listOf(row("1000", "0.2"), row("2000", "12.0"), row("3000", "8.0"), row("4000", "0.1")), null, null)
		assertEquals(listOf("network loss 2000-3000 ms"), stats.networkLossPeriods)
	}

	@Test fun startupGapIsTimeToFirstFrameAndExcludedFromLows()
	{
		val headerCols = PerformanceCsv.header.split(',').size
		fun row(elapsed: String, fps: String) = List(headerCols) { "" }.toMutableList().also {
			it[0] = elapsed; it[4] = fps
		}.joinToString(",")
		val rows = listOf(row("1000", "0"), row("8000", "0"), row("12000", "59"), row("13000", "60"), row("14000", "58"))
		val stats = SessionReportStats.fromCsv("BLUE-LOCK", 0L, 14000L, rows, null, null)
		assertEquals(12000L, stats.timeToFirstFrameMs)
		assertEquals(58.0, stats.low1PctFps!!, 0.01)
		assertEquals(58.0, stats.low01PctFps!!, 0.01)
	}

	@Test fun backgroundWindowsAreNamedAndExcludedFromLows()
	{
		val headerCols = PerformanceCsv.header.split(',').size
		fun row(elapsed: String, fps: String, background: String) = List(headerCols) { "" }.toMutableList().also {
			it[0] = elapsed; it[4] = fps; it[29] = background
		}.joinToString(",")
		val started = 1_704_067_200_000L // 2024-01-01 00:00 UTC; clock text uses the device zone, so only the suffix is asserted
		val rows = listOf(row("1000", "60", "0"), row("2000", "59", "0"), row("3000", "0", "1"), row("4000", "0", "1"), row("5000", "58", "0"))
		val stats = SessionReportStats.fromCsv("BLUE-LOCK", started, 5000L, rows, null, null)
		assertEquals(1, stats.backgroundPeriods.size)
		assertTrue(stats.backgroundPeriods.single().endsWith(", not counted"))
		assertTrue(stats.backgroundPeriods.single().startsWith("App in background "))
		assertEquals(58.0, stats.low1PctFps!!, 0.01)
		assertEquals(59.0, stats.avgFps!!, 0.01)
	}

	@Test fun namesDfsWifiChannelFromTheSessionLog()
	{
		val dfs = SessionReportStats.fromCsv("BLUE-LOCK", 0L, 1000L, emptyList(), null, null,
			"Bitrate: inputs: link=wifi radio=unknown linkSpeed=400 Mbps rssi=-50 dBm freq=5540 MHz")
		assertEquals("Wi-Fi was on DFS channel 5540 MHz; radar detection can stall the radio.", dfs.wifiNote)
		val clear = SessionReportStats.fromCsv("BLUE-LOCK", 0L, 1000L, emptyList(), null, null,
			"Bitrate: inputs: link=wifi radio=unknown linkSpeed=400 Mbps rssi=-50 dBm freq=5785 MHz")
		assertNull(clear.wifiNote)
	}

	@Test fun readsFsrGpuTimeFromTheSessionLog()
	{
		val stats = SessionReportStats.fromCsv("BLUE-LOCK", 0L, 1000L, emptyList(), null, null,
			"FSR GPU time avg 1.25 ms, max 2.50 ms")
		assertEquals(1.25, stats.fsrGpuAvgMs!!, 0.001)
		assertEquals("GPU", stats.fsrTimingKind)
	}

    @Test fun cumulativeReleaseCadenceOverridesLegacyCsvAndNeedsEnoughSamples()
    {
        val short = SessionReportStats.fromCsv("BAT-CAVE", 0L, 2000L, emptyList(), null, null,
            "Pacing: session release cadence samples=120 low1_millifps=21500 low01_millifps=0")
        assertEquals(120L, short.releaseCadenceSamples)
        assertEquals(21.5, short.low1PctFps!!, 0.001)
        assertNull(short.low01PctFps)
        val long = SessionReportStats.fromCsv("BAT-CAVE", 0L, 20000L, emptyList(), null, null,
            "Pacing: session release cadence samples=120 low1_millifps=21500 low01_millifps=0\n" +
            "Pacing: session release cadence samples=1200 low1_millifps=32000 low01_millifps=1500")
        assertEquals(1200L, long.releaseCadenceSamples)
        assertEquals(32.0, long.low1PctFps!!, 0.001)
        assertEquals(1.5, long.low01PctFps!!, 0.001)
    }

    @Test fun sessionDurationUsesElapsedCsvNotFileModificationTime() {
        assertEquals(207246L, SessionReportStats.elapsedDurationMs(listOf("1157,1000", "207246,2000")))
        val stats = SessionReportStats.fromCsv("BAT-CAVE", 0L, 3000L,
            listOf("1157,1000", "207246,2000"), null, null)
        assertEquals(207246L, stats.durationMs)
        assertNull(SessionReportStats.startedAtFromLogName("invalid.log"))
        assertTrue(SessionReportStats.startedAtFromLogName("chiaki_session_2026-12-30_03-41-30-502.log") != null)
    }

    @Test fun rawPeakAndStartupAreSeparateFromSampledRtt() {
        val rows = listOf("1000,,,0,,,,,,", "2000,,,2.5,,,,,,", "3000,,,3.5,,,,,,")
        val stats = SessionReportStats.fromCsv("Console", 0L, 3000L, rows, null, null,
            "session max ACK RTT=156.41 ms, startup RTT=2.31 ms")
        assertEquals(3.0, stats.latencyAvgMs!!, 0.01)
        assertEquals(3.5, stats.latencyWorstMs!!, 0.01)
        assertEquals(156.41, stats.nativeAckPeakMs!!, 0.01)
        assertEquals(2.31, stats.startupRttMs!!, 0.01)
        assertNull(SessionReportStats.fromCsv("Console", 0L, 1000L, rows.take(1), null, null).pingMs)
    }
    @Test fun nativeDecodeWindowsAvoidRepeatedSingleFrameStartupSample() {
        val rows = listOf("1000,,,,,,179.6,179.6,,", "2000,,,,,,179.6,179.6,,", "3000,,,,,,4.0,5.5,,")
        val log = "Latency: decode (input queued -> output released): avg 179.6 ms, p95 179.6 ms, max 179.6 ms over 1 frames, 0 late frame(s) dropped\n" +
            "Latency: decode (input queued -> output released): avg 4.0 ms, p95 5.5 ms, max 9.0 ms over 299 frames, 0 late frame(s) dropped"
        val stats = SessionReportStats.fromCsv("Console", 0L, 5000L, rows, null, null, log)
        assertEquals(300L, stats.nativeDecodeSamples)
        assertEquals((179.6 + 4.0 * 299) / 300, stats.decodeAvgMs!!, 0.001)
        assertEquals(5.5, stats.decodeP95Ms!!, 0.001)
        val noSteady = SessionReportStats.fromCsv("Console", 0L, 1000L, rows, null, null, log.substringBefore('\n'))
        assertEquals(179.6, noSteady.decodeAvgMs!!, 0.001)
        assertNull(noSteady.decodeP95Ms)
    }

    @Test fun audioOutputEstimateIsSeparateFromAppQueueAndUnavailableStaysNull() {
        val row = MutableList(30) { "" }.also { it[0] = "1000"; it[18] = "29.0" }.joinToString(",")
        val log = "Audio output presentation estimate: 10.0 ms (Oboe timestamp)\n" +
            "Audio output presentation estimate: unavailable (ErrorUnimplemented)\n" +
            "Audio output presentation estimate: 14.0 ms (Oboe timestamp)"
        val stats = SessionReportStats.fromCsv("Console", 0L, 1000L, listOf(row), null, null, log)
        assertEquals(29.0, stats.audioDelayMs!!, 0.001)
        assertEquals(12.0, stats.audioOutputEstimateMs!!, 0.001)
        assertNull(SessionReportStats.fromCsv("Console", 0L, 1000L, listOf(row), null, null, "Audio output presentation estimate: unavailable").audioOutputEstimateMs)
    }
    @Test fun reportReadsNewOutputDequeueDefinition() {
        val log = "Latency: decode (input queued -> output dequeued): avg 4.3 ms, p95 5.9 ms, max 8.0 ms over 300 frames, 0 late frame(s) dropped"
        val stats = SessionReportStats.fromCsv("Console", 0L, 5000L, listOf("1000,,,,,,4.3,5.9,,"), null, null, log)
        assertEquals(300L, stats.nativeDecodeSamples)
        assertEquals(4.3, stats.decodeAvgMs!!, 0.001)
    }

    @Test fun receivedBitrateIsNotLaunchRequest() {
        val row = MutableList(30) { "" }.also { it[0] = "1000"; it[1] = "2000" }.joinToString(",")
        val stats = SessionReportStats.fromCsv("PS5", 0L, 1000L, listOf(row), null, null,
            "Bitrate: Auto chose 15000 kbps for 1920x1080@60 requested codec=H265\nBitrate: session summary: 401 s, requested 15000 kbps, delivered avg 2000 / peak 4000")
        assertEquals(15000, stats.requestedBitrateKbps)
        assertEquals("Auto chose", stats.bitrateMode)
        assertEquals(2000.0, stats.bitrateKbps!!, 0.001)
        assertNull(SessionReportStats.fromCsv("PS5", 0L, 1000L, listOf(row), null, null).requestedBitrateKbps)
        assertEquals(2000, SessionReportStats.fromCsv("PS5", 0L, 1000L, listOf(row), null, null, "Bitrate: manual setting 2000 kbps").requestedBitrateKbps)
    }
}
