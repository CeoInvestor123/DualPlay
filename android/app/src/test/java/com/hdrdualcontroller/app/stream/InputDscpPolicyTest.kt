package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputDscpPolicyTest
{
	@Test fun marksOnlyWifiWhenTheToggleIsOn()
	{
		assertTrue(InputDscpPolicy.enabled(toggle = true, wifi = true))
		assertFalse(InputDscpPolicy.enabled(toggle = true, wifi = false))
		assertFalse(InputDscpPolicy.enabled(toggle = false, wifi = true))
	}
}
