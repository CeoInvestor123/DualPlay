package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.CRC32

class LightbarTest
{
	private fun crcOk(report: ByteArray): Boolean
	{
		val crc = CRC32()
		crc.update(0xA2)
		crc.update(report, 0, report.size - 4)
		val v = crc.value
		for(i in 0 until 4)
			if(report[report.size - 4 + i] != ((v shr (8 * i)) and 0xff).toByte())
				return false
		return true
	}

	@Test fun usbReportSetsLightbarBitsAndRgb()
	{
		val r = OutputReportBuilder.lightbarUsb(0x12AB34)
		assertEquals(63, r.size)
		assertEquals(0x02, r[0].toInt() and 0xff)
		assertEquals(0x04, (r[1 + 1].toInt() and 0x04)) // enable bits 2, lightbar control
		assertEquals(0x12, r[1 + 44].toInt() and 0xff)
		assertEquals(0xAB, r[1 + 45].toInt() and 0xff)
		assertEquals(0x34, r[1 + 46].toInt() and 0xff)
		assertEquals(0, r[1].toInt()) // no trigger/rumble bits touched
	}

	@Test fun bluetoothReportHasIdTagSequenceAndValidCrc()
	{
		val r = OutputReportBuilder.lightbarBluetooth(0x00FF80, sequence = 5)
		assertEquals(78, r.size)
		assertEquals(0x31, r[0].toInt() and 0xff)
		assertEquals(0x50, r[1].toInt() and 0xff)
		assertEquals(0x10, r[2].toInt() and 0xff)
		assertEquals(0x04, r[3 + 1].toInt() and 0x04)
		assertEquals(0x00, r[3 + 44].toInt() and 0xff)
		assertEquals(0xFF, r[3 + 45].toInt() and 0xff)
		assertEquals(0x80, r[3 + 46].toInt() and 0xff)
		assertTrue(crcOk(r))
		// a flipped byte breaks the CRC
		val bad = r.copyOf(); bad[10] = 1
		assertTrue(!crcOk(bad))
	}

	@Test fun lightbarMergesIntoTriggerAndRumbleReportWithoutLosingThem()
	{
		val base = OutputReportBuilder.outputBluetooth(TriggerEffect.CONSTANT_RESISTANCE, TriggerEffect.PULSE, rumble = 120, sequence = 3, rumbleRight = 60)
		val merged = OutputReportBuilder.withLightbarBluetooth(base, 0xFF0000)
		// triggers and motors unchanged
		for(i in listOf(0, 2, 3 + 2, 3 + 3, 3 + 10, 3 + 21, 3 + 38))
			assertEquals("byte " + i, base[i], merged[i])
		assertEquals(base[3].toInt() and 0xff, merged[3].toInt() and 0xff)
		assertEquals(120, merged[3 + 3].toInt() and 0xff)
		assertEquals(60, merged[3 + 2].toInt() and 0xff)
		// lightbar added, motor power bit kept
		assertEquals(0x04, merged[3 + 1].toInt() and 0x04)
		assertEquals(base[3 + 1].toInt() and 0xff, merged[3 + 1].toInt() and 0xFB)
		assertEquals(0xFF, merged[3 + 44].toInt() and 0xff)
		assertTrue(crcOk(merged))
	}

	@Test fun usbMergeKeepsTriggers()
	{
		val r = DualSenseFeedbackReports.usbWithLightbar(TriggerEffect.CONSTANT_RESISTANCE, null, 50, null, 0x0000FF)
		val plain = DualSenseFeedbackReports.usb(TriggerEffect.CONSTANT_RESISTANCE, null, 50, null)
		assertEquals(plain[1].toInt(), r[1].toInt())
		assertEquals(plain[1 + 21].toInt(), r[1 + 21].toInt())
		assertEquals(0x04, r[2].toInt() and 0x04)
		assertEquals(0xFF, r[1 + 46].toInt() and 0xff)
		// no lightbar: identical to the plain report
		assertTrue(plain.contentEquals(DualSenseFeedbackReports.usbWithLightbar(TriggerEffect.CONSTANT_RESISTANCE, null, 50, null, null)))
	}

	@Test fun overrideWinsOverGameColour()
	{
		assertEquals(0xFF0000, LightbarLogic.effective(0xFF0000, 0x00FF00))
		assertEquals(0x00FF00, LightbarLogic.effective(null, 0x00FF00))
		assertEquals(LightbarLogic.DEFAULT_COLOR, LightbarLogic.effective(null, null))
		assertEquals("#0A0B0C", LightbarLogic.hex(0x0A0B0C))
	}

	@Test fun hsvRoundTrip()
	{
		assertEquals(0xFF0000, LightbarLogic.hsvToRgb(0f, 1f, 1f))
		assertEquals(0x00FF00, LightbarLogic.hsvToRgb(120f, 1f, 1f))
		assertEquals(0x0000FF, LightbarLogic.hsvToRgb(240f, 1f, 1f))
		assertEquals(0x800000, LightbarLogic.hsvToRgb(0f, 1f, 128f / 255f))
		for(c in LightbarLogic.PRESETS)
		{
			val (h, s, v) = LightbarLogic.rgbToHsv(c)
			assertEquals(Integer.toHexString(c), Integer.toHexString(LightbarLogic.hsvToRgb(h, s, v)))
		}
	}
}
