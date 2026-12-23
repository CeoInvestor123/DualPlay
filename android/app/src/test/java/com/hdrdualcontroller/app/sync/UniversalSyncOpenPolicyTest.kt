package com.hdrdualcontroller.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalSyncOpenPolicyTest
{
	@Test fun initialStateIsSafeToRender()
	{
		val state = UniversalSyncOpenPolicy.initial()
		assertFalse(state.running)
		assertEquals("Not paired", state.status)
		assertNull(state.lastError)
		assertEquals("", state.pairingCode)
	}

	@Test fun openingWithWifiAndNsdStaysUnpairedWithoutError()
	{
		val opened = UniversalSyncOpenPolicy.opened("123456", null, wifiAvailable = true, nsdAvailable = true)
		assertTrue(opened.running)
		assertEquals("123456", opened.pairingCode)
		assertEquals("Not paired", opened.status)
		assertNull(opened.lastError)
		assertTrue(UniversalSyncOpenPolicy.canOpenWithoutCrash(true, true))
	}

	@Test fun openingWithWifiOffOrNsdMissingNeverThrows()
	{
		val wifiOff = UniversalSyncOpenPolicy.opened("654321", null, wifiAvailable = false, nsdAvailable = true)
		assertTrue(wifiOff.status.contains("Wi-Fi is off"))
		assertTrue(UniversalSyncOpenPolicy.canOpenWithoutCrash(false, true))
		val nsdOff = UniversalSyncOpenPolicy.opened("654321", "Living Room", wifiAvailable = true, nsdAvailable = false)
		assertTrue(nsdOff.status.contains("discovery is unavailable"))
		assertTrue(UniversalSyncOpenPolicy.canOpenWithoutCrash(true, false))
		assertTrue(UniversalSyncOpenPolicy.canOpenWithoutCrash(false, false))
	}
}
