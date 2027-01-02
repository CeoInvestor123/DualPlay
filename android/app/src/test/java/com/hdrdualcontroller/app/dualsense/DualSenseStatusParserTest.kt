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
        val crc = java.util.zip.CRC32().apply { update(0xA1); update(it,0,74) }.value
        for(i in 0..3) it[74+i] = (crc shr (i*8)).toByte()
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

    @Test fun chargingFullBitDoesNotFake100AndSharedStatusExpires() {
        val charging = DualSenseStatusParser.parse(bt(0x17,0))!!
        val fullFlag = DualSenseStatusParser.parse(bt(0x27,0))!!
        val unplugged = DualSenseStatusParser.parse(bt(0x07,0))!!
        assertEquals(75,charging.batteryPercent)
        assertEquals(75,fullFlag.batteryPercent)
        assertTrue(fullFlag.charging)
        assertFalse(unplugged.charging)
        ControllerBatterySnapshot.record("test-pad", "Bluetooth", charging, 1L)
        assertEquals(charging, ControllerBatterySnapshot.current("test-pad","Bluetooth",2L))
        assertNull(ControllerBatterySnapshot.current("test-pad","USB",2L))
        ControllerBatterySnapshot.record("test-pad","Bluetooth",unplugged,3L)
        assertEquals(unplugged,ControllerBatterySnapshot.current("test-pad","Bluetooth",4L))
        assertEquals(unplugged, ControllerBatterySnapshot.current("test-pad","Bluetooth",ControllerBatterySnapshot.TTL_NS+4L))
        ControllerBatterySnapshot.invalidate("test-pad")
    }

    @Test fun syntheticEdgeFullReportInputAndStatusAreIndependent() {
        val report = bt(0x15, 3)
        report[2] = 128.toByte(); report[3] = 0; report[4] = 255.toByte(); report[5] = 128.toByte()
        report[6] = 64; report[7] = 127; report[9] = 0x28
        val crc = java.util.zip.CRC32().apply { update(0xA1); update(report,0,74) }.value
        for(i in 0..3) report[74+i] = (crc shr (i*8)).toByte()
        val input = DualSenseEdge.parseState(report, 0x31)!!
        assertEquals(0, input.leftX.toInt()); assertEquals(-32767, input.leftY.toInt())
        assertEquals(32639, input.rightX.toInt()); assertEquals(0, input.rightY.toInt())
        assertEquals(com.hdrdualcontroller.app.lib.ControllerState.BUTTON_CROSS, input.buttons);
        assertEquals(64, input.l2State.toInt()); assertEquals(127, input.r2State.toInt())
        val status = DualSenseStatusParser.parse(report)!!
        assertEquals(55, status.batteryPercent); assertTrue(status.charging)
        assertTrue(status.headphonesPlugged); assertTrue(status.micPlugged)
        report[74] = (report[74].toInt() xor 1).toByte()
        assertNull(DualSenseStatusParser.parse(report))
        assertEquals(input.leftX, DualSenseEdge.parseState(report, 0x31)!!.leftX)
    }

	@Test fun rejectsCorruptFullReport() {
        val report = bt(0x17,0)
        report[55] = 3
        assertNull(DualSenseStatusParser.parse(report))
    }

    @Test fun rejectsShortOrUnknown()
	{
		assertNull(DualSenseStatusParser.parse(null))
		assertNull(DualSenseStatusParser.parse(byteArrayOf(0x31, 0, 0)))
		assertNull(DualSenseStatusParser.parse(ByteArray(10).also { it[0] = 0x01 }))
		assertNull(DualSenseStatusParser.parse(ByteArray(78).also { it[0] = 0x02 }))
	}
}
