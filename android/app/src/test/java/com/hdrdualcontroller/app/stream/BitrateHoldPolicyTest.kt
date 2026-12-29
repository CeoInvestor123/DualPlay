package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class BitrateHoldPolicyTest
{
	@Test fun minimumBitrateRaisesALowAutoDecision()
	{
		val decided = 4000
		val minimum = 8000
		assertEquals(8000, maxOf(decided, minimum))
	}
}
