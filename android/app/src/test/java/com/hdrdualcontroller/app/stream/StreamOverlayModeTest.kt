// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamOverlayModeTest {
	@Test fun statusAndMiniToggleAmongFullMiniAndOff() {
		assertEquals(StreamOverlayMode.FULL, StreamOverlayMode.OFF.toggleStatus())
		assertEquals(StreamOverlayMode.OFF, StreamOverlayMode.FULL.toggleStatus())
		assertEquals(StreamOverlayMode.FULL, StreamOverlayMode.MINI.toggleStatus())
		assertEquals(StreamOverlayMode.MINI, StreamOverlayMode.OFF.toggleMini())
		assertEquals(StreamOverlayMode.OFF, StreamOverlayMode.MINI.toggleMini())
		assertEquals(StreamOverlayMode.MINI, StreamOverlayMode.FULL.toggleMini())
	}

	@Test fun storedFlagsMapToASingleMode() {
		assertEquals(StreamOverlayMode.OFF, StreamOverlayMode.from(false, false))
		assertEquals(StreamOverlayMode.OFF, StreamOverlayMode.from(false, true))
		assertEquals(StreamOverlayMode.FULL, StreamOverlayMode.from(true, false))
		assertEquals(StreamOverlayMode.MINI, StreamOverlayMode.from(true, true))
	}

	@Test fun settingsRoundTripKeepsOffMiniAndFull() {
		for(mode in StreamOverlayMode.values()) {
			val (enabled, mini) = mode.storedFlags()
			assertEquals(mode, StreamOverlayMode.from(enabled, mini))
		}
		assertEquals(false to false, StreamOverlayMode.OFF.storedFlags())
		assertEquals(true to true, StreamOverlayMode.MINI.storedFlags())
		assertEquals(true to false, StreamOverlayMode.FULL.storedFlags())
	}
}
