// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamBackPolicyTest {
	@Test fun dialogsAndOverlaysAreNotAnExit() {
		assertEquals(StreamBackPolicy.Result.DEFER, StreamBackPolicy.onBack(true, true, 0L, 1000L))
		assertEquals(StreamBackPolicy.Result.CLOSE_OVERLAY, StreamBackPolicy.onBack(false, true, 50L, 1000L))
	}

	@Test fun secondPressInsideTheWindowLeavesTheStream() {
		assertEquals(StreamBackPolicy.Result.ARM, StreamBackPolicy.onBack(false, false, 0L, 5000L))
		assertEquals(StreamBackPolicy.Result.EXIT, StreamBackPolicy.onBack(false, false, 5000L, 6500L))
		assertEquals(StreamBackPolicy.Result.ARM, StreamBackPolicy.onBack(false, false, 5000L, 7001L))
	}
}
