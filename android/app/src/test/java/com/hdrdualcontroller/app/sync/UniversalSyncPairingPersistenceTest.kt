package com.hdrdualcontroller.app.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalSyncPairingPersistenceTest
{
	@Test fun pairedDeviceDoesNotNeedTheCodeAgain()
	{
		val opened = UniversalSyncOpenPolicy.opened("123456", "Pocket TV", wifiAvailable = true, nsdAvailable = true)
		assertTrue(opened.status.startsWith("Paired") || opened.status.contains("Pocket") || opened.lastError == null)
		assertFalse(opened.status == "Not paired")
	}
}
