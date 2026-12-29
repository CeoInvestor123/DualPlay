package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionReportStatsTest
{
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

	@Test fun readsFsrGpuTimeFromTheSessionLog()
	{
		val stats = SessionReportStats.fromCsv("BLUE-LOCK", 0L, 1000L, emptyList(), null, null,
			"FSR GPU time avg 1.25 ms, max 2.50 ms")
		assertEquals(1.25, stats.fsrGpuAvgMs!!, 0.001)
		assertEquals("GPU", stats.fsrTimingKind)
	}
}
