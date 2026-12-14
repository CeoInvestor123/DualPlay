// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualSenseTouchpadTest
{
	/** Bluetooth 0x31 report; common block at offset 2. */
	private fun bt(click: Boolean, t1Down: Boolean, x1: Int, y1: Int, t2Down: Boolean = false, x2: Int = 0, y2: Int = 0): ByteArray
	{
		val r = ByteArray(77)
		r[0] = 0x31
		val c = 2
		r[c + 9] = (if(click) 0x02 else 0).toByte()
		fun put(counter: Int, d: Int, down: Boolean, x: Int, y: Int, id: Int)
		{
			r[c + counter] = ((if(down) 0 else 0x80) or id).toByte()
			r[c + d] = (x and 0xFF).toByte()
			r[c + d + 1] = (((x shr 8) and 0x0F) or ((y and 0x0F) shl 4)).toByte()
			r[c + d + 2] = ((y shr 4) and 0xFF).toByte()
		}
		put(32, 33, t1Down, x1, y1, 5)
		put(36, 37, t2Down, x2, y2, 6)
		return r
	}

	@Test fun clickAndFirstTouchAreDecoded()
	{
		val s = DualSenseEdge.parseTouchpad(bt(click = true, t1Down = true, x1 = 1000, y1 = 500), DualSenseEdge.REPORT_BT)!!
		assertTrue(s.click)
		assertTrue(s.points[0].down)
		assertEquals(1000, s.points[0].x)
		assertEquals(500, s.points[0].y)
		assertEquals(5, s.points[0].id)
		assertFalse(s.points[1].down)
	}

	@Test fun releasedTouchAndNoClick()
	{
		val s = DualSenseEdge.parseTouchpad(bt(click = false, t1Down = false, x1 = 10, y1 = 20, t2Down = true, x2 = 1919, y2 = 1079), DualSenseEdge.REPORT_BT)!!
		assertFalse(s.click)
		assertFalse(s.points[0].down)
		assertTrue(s.points[1].down)
		assertEquals(1919, s.points[1].x)
		assertEquals(1079, s.points[1].y)
	}

	@Test fun reportWithoutIdAndUsbLayout()
	{
		val withId = bt(click = true, t1Down = true, x1 = 300, y1 = 200)
		val s = DualSenseEdge.parseTouchpad(withId.copyOfRange(1, withId.size), DualSenseEdge.REPORT_BT)!!
		assertTrue(s.click)
		assertEquals(300, s.points[0].x)
		val usb = ByteArray(63)
		usb[0] = 0x01
		usb[1 + 9] = 0x02
		usb[1 + 32] = 0x01
		usb[1 + 33] = 0x64
		val u = DualSenseEdge.parseTouchpad(usb, DualSenseEdge.REPORT_USB)!!
		assertTrue(u.click)
		assertTrue(u.points[0].down)
		assertEquals(100, u.points[0].x)
	}

	@Test fun scalingAndBadReports()
	{
		assertEquals(0, DualSenseEdge.scaleTouch(0, 1919, 1920))
		assertEquals(1919, DualSenseEdge.scaleTouch(1919, 1919, 1920))
		assertEquals(941, DualSenseEdge.scaleTouch(1079, 1079, 942))
		assertEquals(941, DualSenseEdge.scaleTouch(5000, 1079, 942))
		assertNull(DualSenseEdge.parseTouchpad(null, DualSenseEdge.REPORT_BT))
		assertNull(DualSenseEdge.parseTouchpad(ByteArray(10), DualSenseEdge.REPORT_BT))
	}
}
