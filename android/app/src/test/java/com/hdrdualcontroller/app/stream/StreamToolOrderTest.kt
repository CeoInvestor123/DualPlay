// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamToolOrderTest {
	@Test fun legacyOrderGainsMiniBesideStatus() {
		val saved = listOf("pip", "status", "lightbar", "mapping", "break")
		assertEquals(listOf("pip", "status", "mini", "lightbar", "mapping", "break", "autotune"), StreamToolOrder.resolve(saved))
	}

	@Test fun customOrderThatAlreadyHasMiniIsKept() {
		val saved = listOf("mini", "pip", "status", "break", "mapping", "lightbar")
		assertEquals(saved + "autotune", StreamToolOrder.resolve(saved))
		assertEquals(StreamToolOrder.current, StreamToolOrder.resolve(null))
		assertEquals(StreamToolOrder.current, StreamToolOrder.resolve(listOf("status", "nope")))
	}
}
