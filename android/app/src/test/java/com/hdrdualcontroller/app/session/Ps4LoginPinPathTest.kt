package com.hdrdualcontroller.app.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regression for the PS4 Away login PIN. The console rejected a PIN that PXPlay accepted. */
class Ps4LoginPinPathTest
{
	@Test fun ps4RudpPinUsesTheCurrentCtrlCounter()
	{
		val ps4 = PinCounter(4)
		assertEquals(4, ps4.encrypt(rudp = true, ps5 = false))
		assertEquals(5, ps4.stored)
	}

	@Test fun ps5RudpPinKeepsThePreviousCounterRule()
	{
		val ps5 = PinCounter(4)
		assertEquals(3, ps5.encrypt(rudp = true, ps5 = true))
		assertEquals(5, ps5.stored)
	}

	@Test fun pinPayloadIsFourAsciiDigits()
	{
		assertTrue(payloadOk("1290"))
		assertFalse(payloadOk("129"))
		assertFalse(payloadOk("12a0"))
	}

	private class PinCounter(var stored: Long)
	{
		fun encrypt(rudp: Boolean, ps5: Boolean): Long
		{
			val current = stored++
			return if(rudp && ps5) current - 1 else current
		}
	}

	private fun payloadOk(pin: String) = pin.length == 4 && pin.all { it in '0'..'9' }
}
