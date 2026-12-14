// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualSenseEdgeTest
{
	private fun bt(buttons2: Int, size: Int = 78) = ByteArray(size).also { it[0] = 0x31; it[1] = 0x01; it[11] = buttons2.toByte() }
	private fun usb(buttons2: Int, size: Int = 64) = ByteArray(size).also { it[0] = 0x01; it[10] = buttons2.toByte() }

	@Test fun detectsTheEdgeByIdsAndName()
	{
		assertTrue(DualSenseEdge.isEdge(0x054c, 0x0df2, null))
		assertTrue(DualSenseEdge.isEdge(0, 0, "DualSense Edge Wireless Controller"))
		assertFalse(DualSenseEdge.isEdge(0x054c, 0x0ce6, "DualSense Wireless Controller"))
		assertFalse(DualSenseEdge.isEdge(0x045e, 0x0df2, "Other"))
	}

	@Test fun bluetoothReportBitsMapToTheFourExtraButtons()
	{
		assertEquals(0, DualSenseEdge.parse(bt(0x00)))
		assertEquals(DualSenseEdge.Button.LEFT_FN.bit, DualSenseEdge.parse(bt(0x10)))
		assertEquals(DualSenseEdge.Button.RIGHT_FN.bit, DualSenseEdge.parse(bt(0x20)))
		assertEquals(DualSenseEdge.Button.LEFT_PADDLE.bit, DualSenseEdge.parse(bt(0x40)))
		assertEquals(DualSenseEdge.Button.RIGHT_PADDLE.bit, DualSenseEdge.parse(bt(0x80)))
		assertEquals(0xF4, DualSenseEdge.parse(bt(0xFF))) // PS 0x01 and touchpad 0x02 are not read here; 0x04 is the mute button
		assertEquals(DualSenseEdge.MUTE_BIT, DualSenseEdge.parse(bt(0x04)))
		assertEquals(0, DualSenseEdge.parse(bt(0x03)))
	}

	@Test fun usbReportUsesTheOneByteEarlierOffset()
	{
		assertEquals(DualSenseEdge.Button.LEFT_PADDLE.bit, DualSenseEdge.parse(usb(0x40)))
		assertEquals(listOf(DualSenseEdge.Button.LEFT_FN, DualSenseEdge.Button.RIGHT_PADDLE), DualSenseEdge.buttonsIn(DualSenseEdge.parse(usb(0x90))!!))
	}

	@Test fun shortOrUnknownReportsAreRejected()
	{
		assertNull(DualSenseEdge.parse(null))
		assertNull(DualSenseEdge.parse(ByteArray(0)))
		assertNull(DualSenseEdge.parse(bt(0x40, size = 20)))
		assertNull(DualSenseEdge.parse(ByteArray(10).also { it[0] = 0x01 })) // Bluetooth "simple" 0x01 report
		assertNull(DualSenseEdge.parse(ByteArray(78).also { it[0] = 0x32 }))
	}

	@Test fun reportWithoutItsIdByteIsAccepted()
	{
		val withId = bt(0x20)
		assertEquals(0x20, DualSenseEdge.parse(withId.copyOfRange(1, withId.size), DualSenseEdge.REPORT_BT))
		assertEquals(0x20, DualSenseEdge.parse(withId, DualSenseEdge.REPORT_BT))
	}

	@Test fun describeShowsRawBitsForTheLog()
	{
		val text = DualSenseEdge.describe(bt(0x41))
		assertTrue(text, text.contains("report 0x31") && text.contains("(78 bytes)"))
		assertTrue(text, text.contains("extra bits=0x40 (LEFT_PADDLE)"))
		assertTrue(DualSenseEdge.describe(bt(0)).contains("none"))
	}
}
