package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniOverlayFormatTest {
	@Test fun labelsStayComplete() {
		val lines = MiniOverlayFormat.lines("59.8", "18.40", "32", "0.0", "70%", "Wi-Fi")
		assertEquals(listOf(
			"FPS 59.8", "Received 18.40 Mbps", "RTT 32 ms", "Loss 0.0%", "Battery 70%", "Network Wi-Fi"
		), lines)
		assertTrue(lines.all(MiniOverlayFormat::intact))
		assertFalse(MiniOverlayFormat.intact("Batter"))
		assertFalse(MiniOverlayFormat.intact("Netw"))
		assertFalse(MiniOverlayFormat.intact("Loss 0"))
	}

	@Test fun connectedControllerKeepsLastBatteryInsteadOfPlaceholder() {
		assertEquals("79%", MiniOverlayFormat.batteryValue(true, 79, null))
		assertEquals("79%", MiniOverlayFormat.batteryValue(true, null, 79))
		assertEquals("--", MiniOverlayFormat.batteryValue(false, 79, 79))
		assertEquals("--", MiniOverlayFormat.batteryValue(true, null, null))
	}

	@Test fun networkKeepsLastLiveLabel() {
		assertEquals("Wi-Fi", MiniOverlayFormat.networkValue("Wi-Fi", null))
		assertEquals("Wi-Fi", MiniOverlayFormat.networkValue(null, "Wi-Fi"))
		assertEquals("Wi-Fi", MiniOverlayFormat.networkValue("Unknown", "Wi-Fi"))
		assertEquals("--", MiniOverlayFormat.networkValue(null, null))
	}
}
