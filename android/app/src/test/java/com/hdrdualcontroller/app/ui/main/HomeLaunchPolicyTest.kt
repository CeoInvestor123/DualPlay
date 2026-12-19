package com.hdrdualcontroller.app.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeLaunchPolicyTest {
	@Test fun tvFocusWaitsUntilTheHomeTabIsAttachedAndLaidOut() {
		assertFalse(HomeLaunchPolicy.canRequestTvFocus(television = true, attached = false, laidOut = false))
		assertFalse(HomeLaunchPolicy.canRequestTvFocus(television = true, attached = true, laidOut = false))
		assertFalse(HomeLaunchPolicy.canRequestTvFocus(television = false, attached = true, laidOut = true))
		assertTrue(HomeLaunchPolicy.canRequestTvFocus(television = true, attached = true, laidOut = true))
	}

	@Test fun psnRefreshFailuresStayUserVisibleWithoutCrashing() {
		assertEquals("token store unavailable", HomeLaunchPolicy.refreshFailureMessage(IllegalStateException("token store unavailable")))
		assertEquals("RuntimeException", HomeLaunchPolicy.refreshFailureMessage(RuntimeException()))
		assertTrue(HomeLaunchPolicy.shouldSkipDuplicateRefresh(true))
		assertFalse(HomeLaunchPolicy.shouldSkipDuplicateRefresh(false))
	}
}
