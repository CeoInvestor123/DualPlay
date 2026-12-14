// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import com.hdrdualcontroller.app.lib.ControllerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualSenseEdgeStateTest
{
	/** A Bluetooth 0x31 report (77 bytes) with the common block at offset 2. */
	private fun bt(lx: Int = 128, ly: Int = 128, rx: Int = 128, ry: Int = 128, l2: Int = 0, r2: Int = 0, b0: Int = 0x08, b1: Int = 0, b2: Int = 0): ByteArray
	{
		val r = ByteArray(77)
		r[0] = 0x31
		val c = 2
		r[c] = lx.toByte(); r[c + 1] = ly.toByte(); r[c + 2] = rx.toByte(); r[c + 3] = ry.toByte(); r[c + 4] = l2.toByte(); r[c + 5] = r2.toByte()
		r[c + 7] = b0.toByte(); r[c + 8] = b1.toByte(); r[c + 9] = b2.toByte()
		return r
	}

	@Test fun idleReportIsNeutral()
	{
		val s = DualSenseEdge.parseState(bt(), DualSenseEdge.REPORT_BT)!!
		assertEquals(0U, s.buttons)
		assertEquals(0, s.leftX.toInt()); assertEquals(0, s.leftY.toInt()); assertEquals(0, s.rightX.toInt()); assertEquals(0, s.rightY.toInt())
		assertEquals(0.toUByte(), s.l2State)
	}

	@Test fun sticksTriggersAndButtonsAreDecoded()
	{
		val s = DualSenseEdge.parseState(bt(lx = 255, ly = 0, l2 = 200, r2 = 10, b0 = 0x20 or 0x02, b1 = 0x01 or 0x20 or 0x40, b2 = 0x01 or 0x02), DualSenseEdge.REPORT_BT)!!
		assertTrue(s.leftX > 30000)
		assertEquals(-32767, s.leftY.toInt())
		assertEquals(200.toUByte(), s.l2State)
		assertEquals(10.toUByte(), s.r2State)
		val expected = ControllerState.BUTTON_CROSS or ControllerState.BUTTON_DPAD_RIGHT or ControllerState.BUTTON_L1 or ControllerState.BUTTON_OPTIONS or
			ControllerState.BUTTON_L3 or ControllerState.BUTTON_PS or ControllerState.BUTTON_TOUCHPAD
		assertEquals(expected, s.buttons)
	}

	@Test fun hatDiagonalsAndReportWithoutIdWork()
	{
		val withId = bt(b0 = 0x05)
		assertEquals(ControllerState.BUTTON_DPAD_DOWN or ControllerState.BUTTON_DPAD_LEFT, DualSenseEdge.parseState(withId, DualSenseEdge.REPORT_BT)!!.buttons)
		// the same report delivered without its report id byte
		assertEquals(ControllerState.BUTTON_DPAD_DOWN or ControllerState.BUTTON_DPAD_LEFT, DualSenseEdge.parseState(withId.copyOfRange(1, withId.size), DualSenseEdge.REPORT_BT)!!.buttons)
	}

	@Test fun unusableReportsAreRejected()
	{
		assertNull(DualSenseEdge.parseState(null, DualSenseEdge.REPORT_BT))
		assertNull(DualSenseEdge.parseState(ByteArray(10), DualSenseEdge.REPORT_BT))
	}
}
