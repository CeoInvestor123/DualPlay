// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualSenseStatusParserTest
{
	private fun bt(status0: Int, status1: Int) = ByteArray(78).also {
		it[0] = 0x31
		it[54] = status0.toByte()
		it[55] = status1.toByte()
	}

	@Test fun btBatteryAndJack()
	{
		val s = DualSenseStatusParser.parse(bt(0x07, 0x00))!!
		assertEquals(0x31, s.reportId)
		assertEquals(7, s.batteryLevel)
		assertEquals(75, s.batteryPercent)
		assertEquals(DualSenseStatusParser.Charge.DISCHARGING, s.charge)
		assertFalse(s.headphonesPlugged)
		assertFalse(s.charging)
	}

	@Test fun btChargingWithHeadphones()
	{
		val s = DualSenseStatusParser.parse(bt(0x15, 0x01))!!
		assertEquals(55, s.batteryPercent)
		assertEquals(DualSenseStatusParser.Charge.CHARGING, s.charge)
		assertTrue(s.charging)
		assertTrue(s.headphonesPlugged)
	}

	@Test fun btFullAndMic()
	{
		val s = DualSenseStatusParser.parse(bt(0x2A, 0x02))!!
		assertEquals(100, s.batteryPercent)
		assertTrue(s.charging)
		assertFalse(s.headphonesPlugged)
		assertTrue(s.micPlugged)
	}

	@Test fun btWithoutReportId()
	{
		val full = bt(0x07, 0x00)
		val s = DualSenseStatusParser.parse(full.copyOfRange(1, full.size), 0x31)!!
		assertEquals(75, s.batteryPercent)
	}

	@Test fun usbReport()
	{
		val r = ByteArray(64).also { it[0] = 0x01; it[53] = 0x03; it[54] = 0x01 }
		val s = DualSenseStatusParser.parse(r)!!
		assertEquals(35, s.batteryPercent)
		assertTrue(s.headphonesPlugged)
	}

    @Test fun chargingDoesNotRoundDown() {
        assertEquals(85, DualSenseStatusParser.parse(bt(0x08, 0))!!.batteryPercent)
        assertEquals(85, DualSenseStatusParser.parse(bt(0x18, 0))!!.batteryPercent)
    }

	@Test fun rejectsShortOrUnknown()
	{
		assertNull(DualSenseStatusParser.parse(null))
		assertNull(DualSenseStatusParser.parse(byteArrayOf(0x31, 0, 0)))
		assertNull(DualSenseStatusParser.parse(ByteArray(10).also { it[0] = 0x01 }))
		assertNull(DualSenseStatusParser.parse(ByteArray(78).also { it[0] = 0x02 }))
	}
}
