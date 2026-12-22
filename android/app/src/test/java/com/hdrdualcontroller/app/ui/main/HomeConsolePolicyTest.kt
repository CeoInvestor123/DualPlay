package com.hdrdualcontroller.app.ui.main

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeConsolePolicyTest {
	private val cave = HomeConsolePolicy.Entry("lan:1", "Bat-Cave", true, true)
	private val den = HomeConsolePolicy.Entry("psn:2", "Cat-Den", false, true)
	private val blue = HomeConsolePolicy.Entry("psn:3", "BLUE-LOCK", false, true)

	@Test fun legendNumbersFollowTheLiveRegisteredList() {
		val numbered = HomeConsolePolicy.numbered(listOf(cave, den, blue))
		assertEquals(listOf(1, 2, 3), numbered.map { it.first })
		assertEquals("1  Bat-Cave", HomeConsolePolicy.legendLabel(1, "Bat-Cave"))
		assertEquals("2  Console", HomeConsolePolicy.legendLabel(2, "  "))
	}

	@Test fun localFirstPutsLanRoutesAheadOfRemote() {
		val sorted = HomeConsolePolicy.sort(listOf(blue, cave, den), localFirst = true)
		assertEquals(listOf("Bat-Cave", "BLUE-LOCK", "Cat-Den"), sorted.map { it.name })
		val remoteFirst = HomeConsolePolicy.sort(listOf(cave, den, blue), localFirst = false)
		assertEquals("Bat-Cave", remoteFirst.last().name)
	}

	@Test fun consoleGridAdaptsToDeviceAndWidth() {
		assertEquals(1, HomeConsolePolicy.consoleColumns(411, false))
		assertEquals(2, HomeConsolePolicy.consoleColumns(960, true))
		assertEquals(3, HomeConsolePolicy.consoleColumns(1280, true))
		assertEquals(32, HomeConsolePolicy.contentPadding(true))
	}
	@Test fun televisionFitsMoreSmallerGameTiles() {
		assertEquals(4, HomeConsolePolicy.columns(960, true))
		assertEquals(5, HomeConsolePolicy.columns(1440, true))
		assertEquals(2, HomeConsolePolicy.columns(411, false))
	}
	@Test fun recentlyPlayedColumnsAdaptToWidth() {
		assertEquals(2, HomeConsolePolicy.columns(720))
		assertEquals(3, HomeConsolePolicy.columns(900))
		assertEquals(4, HomeConsolePolicy.columns(1280))
		assertEquals("Cat-Den · Remote", HomeConsolePolicy.routeCaption("Cat-Den", false))
	}
}
