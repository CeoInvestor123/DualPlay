// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class XrGlassesPolicyTest {
	@Test fun scaleClampsToNinetyThroughOneHundred() {
		assertEquals(90, XrGlassesPolicy.clampScalePercent(80))
		assertEquals(90, XrGlassesPolicy.clampScalePercent(90))
		assertEquals(96, XrGlassesPolicy.clampScalePercent(96))
		assertEquals(100, XrGlassesPolicy.clampScalePercent(100))
		assertEquals(100, XrGlassesPolicy.clampScalePercent(120))
	}

	@Test fun defaultScaleIsNinetySixWhenXrIsOnAndOneHundredWhenOff() {
		assertEquals(96, XrGlassesPolicy.defaultScalePercent(true))
		assertEquals(100, XrGlassesPolicy.defaultScalePercent(false))
		assertEquals(100, XrGlassesPolicy.effectiveScalePercent(false, 96))
		assertEquals(96, XrGlassesPolicy.effectiveScalePercent(true, 96))
		assertEquals(90, XrGlassesPolicy.effectiveScalePercent(true, 70))
		assertEquals(100, XrGlassesPolicy.effectiveScalePercent(true, 140))
		assertEquals(0.96f, XrGlassesPolicy.scaleFraction(true, 96), 0.0001f)
		assertEquals(1f, XrGlassesPolicy.scaleFraction(false, 96), 0.0001f)
	}

	@Test fun safeAreaInsetsApplyOnlyWhenXrModeIsOn() {
		assertEquals(XrGlassesPolicy.Insets(0, 0), XrGlassesPolicy.hudInsetsDp(false))
		assertEquals(XrGlassesPolicy.Insets(36, 24), XrGlassesPolicy.hudInsetsDp(true))
		assertEquals(XrGlassesPolicy.Insets(40, 32), XrGlassesPolicy.hudInsetsDp(true, 40, 32))
		assertEquals(XrGlassesPolicy.Insets(0, 0), XrGlassesPolicy.hudInsetsDp(true, -8, -4))
	}

	@Test fun pocketBlackoutIsPhoneOnlyAndNeedsXrOrAnExternalDisplay() {
		assertTrue(XrGlassesPolicy.pocketBlackoutAvailable(isTv = false))
		assertFalse(XrGlassesPolicy.pocketBlackoutAvailable(isTv = true))
		assertFalse(XrGlassesPolicy.pocketBlackoutActive(true, isTv = true, xrEnabled = true, externalDisplay = true))
		assertFalse(XrGlassesPolicy.pocketBlackoutActive(false, isTv = false, xrEnabled = true, externalDisplay = false))
		assertFalse(XrGlassesPolicy.pocketBlackoutActive(true, isTv = false, xrEnabled = false, externalDisplay = false))
		assertTrue(XrGlassesPolicy.pocketBlackoutActive(true, isTv = false, xrEnabled = true, externalDisplay = false))
		assertTrue(XrGlassesPolicy.pocketBlackoutActive(true, isTv = false, xrEnabled = false, externalDisplay = true))
		assertTrue(XrGlassesPolicy.dimHandheldWindow(pocketBlackoutActive = true, streamOnExternalDisplay = false))
		assertFalse(XrGlassesPolicy.dimHandheldWindow(pocketBlackoutActive = true, streamOnExternalDisplay = true))
	}

	@Test fun nativeSixteenNineIsPreferredOnXrOrPhoneExternalDisplays() {
		assertTrue(XrGlassesPolicy.preferNative16x9(isTv = false, xrEnabled = true, externalDisplay = false))
		assertTrue(XrGlassesPolicy.preferNative16x9(isTv = false, xrEnabled = false, externalDisplay = true))
		assertTrue(XrGlassesPolicy.preferNative16x9(isTv = true, xrEnabled = true, externalDisplay = false))
		assertFalse(XrGlassesPolicy.preferNative16x9(isTv = false, xrEnabled = false, externalDisplay = false))
		assertFalse(XrGlassesPolicy.preferNative16x9(isTv = true, xrEnabled = false, externalDisplay = true))
	}

	@Test fun refreshLockPrefersExactSixtyOrOneHundredTwentyHertz() {
		assertEquals(120f, XrGlassesPolicy.chooseRefreshHz(listOf(60f, 120f, 90f), 60))
		assertEquals(60f, XrGlassesPolicy.chooseRefreshHz(listOf(60f, 90f, 144f), 60))
		assertEquals(120f, XrGlassesPolicy.chooseRefreshHz(listOf(120.0001f, 59.94f), 60))
		assertEquals(60f, XrGlassesPolicy.chooseRefreshHz(listOf(60f), 30))
		assertEquals(120f, XrGlassesPolicy.chooseRefreshHz(listOf(120f), 120))
		assertNull(XrGlassesPolicy.chooseRefreshHz(listOf(90f, 144f), 60))
		assertNull(XrGlassesPolicy.chooseRefreshHz(emptyList(), 60))
		assertNull(XrGlassesPolicy.chooseRefreshHz(listOf(60f, 120f), 0))
	}

    @Test fun pocketTvKeepsCompatibleCurrentOutputAndHonorsSupportedChoice() {
        assertEquals(60f, XrGlassesPolicy.chooseRefreshHz(listOf(60f, 120f), 60, true, 60f))
        assertEquals(120f, XrGlassesPolicy.chooseRefreshHz(listOf(60f, 120f), 60, true, 120f))
        assertEquals(120f, XrGlassesPolicy.chooseRefreshHz(listOf(60f, 120f), 60, true, 60f, 120))
        assertEquals(60f, XrGlassesPolicy.chooseRefreshHz(listOf(60f), 60, true, 60f, 120))
        assertNull(XrGlassesPolicy.chooseRefreshHz(listOf(60f), 120))
        assertEquals(120f, XrGlassesPolicy.chooseRefreshHz(listOf(60f, 120f), 120))
        assertEquals(60f, XrGlassesPolicy.chooseRefreshHz(listOf(90f, 60f, 120f), 60, true, 90f))
    }
    @Test fun tvAutoAvoidsRedundantModeRequest() {
        assertTrue(XrGlassesPolicy.retainTvMode(true, 0, 2, 2))
        assertFalse(XrGlassesPolicy.retainTvMode(true, 120, 2, 2))
        assertFalse(XrGlassesPolicy.retainTvMode(true, 0, 2, 3))
        assertFalse(XrGlassesPolicy.retainTvMode(false, 0, 2, 2))
        assertFalse(XrGlassesPolicy.retainTvMode(true, 0, null, null))
    }
    @Test fun autoOnlyActivatesForNamedGlassesOrManualOptIn() {
        assertTrue(XrGlassesPolicy.enabled(false, true, "VITURE Pro XR", true, emptyList()))
        assertTrue(XrGlassesPolicy.enabled(false, true, "Built-in", true, listOf("VITURE")))
        assertFalse(XrGlassesPolicy.enabled(false, true, "RayNeo Pocket TV Pro", true, emptyList()))
        assertFalse(XrGlassesPolicy.enabled(false, true, "Generic television", true, listOf("HDMI")))
        assertFalse(XrGlassesPolicy.enabled(false, true, "Phone", false, listOf("VITURE")))
        assertFalse(XrGlassesPolicy.enabled(false, false, "VITURE", true, emptyList()))
        assertTrue(XrGlassesPolicy.enabled(true, false, "Unknown", true, emptyList()))
    }
	@Test fun pocketBlackoutRestoresOnExitPauseOrDoubleTap() {
		assertTrue(XrGlassesPolicy.restorePocketBlackout(exiting = true, pausing = false, doubleTap = false))
		assertTrue(XrGlassesPolicy.restorePocketBlackout(exiting = false, pausing = true, doubleTap = false))
		assertTrue(XrGlassesPolicy.restorePocketBlackout(exiting = false, pausing = false, doubleTap = true))
		assertFalse(XrGlassesPolicy.restorePocketBlackout(exiting = false, pausing = false, doubleTap = false))
		assertTrue(XrGlassesPolicy.useTrueBlackBackground(true))
		assertFalse(XrGlassesPolicy.useTrueBlackBackground(false))
		assertTrue(XrGlassesPolicy.lowGlareOverlay(true))
		assertEquals(0xFF000000.toInt(), XrGlassesPolicy.TRUE_BLACK)
	}
}
