package com.hdrdualcontroller.app.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FsrDevicePolicyTest
{
	@Test fun thirtyTwoBitAmlogicMustHoldSixty()
	{
		assertTrue(FsrDevicePolicy.amlogic32(emptyArray(), "amlogic", "ohm", "Amlogic"))
		assertFalse(FsrDevicePolicy.amlogic32(arrayOf("arm64-v8a"), "amlogic", "ohm", "Amlogic"))
		assertTrue(FsrDevicePolicy.missedSixty(54.0, 60, true))
		assertFalse(FsrDevicePolicy.missedSixty(59.0, 60, true))
		assertFalse(FsrDevicePolicy.missedSixty(40.0, 60, false))
	}
}
