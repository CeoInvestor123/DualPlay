// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputReportBuilderTest
{
    @Test fun compactDoubleHapticsReportUsesBothFramesAndSeededCrc() {
        val block = ByteArray(128) { (it - 64).toByte() }
        val report = OutputReportBuilder.hapticsBluetoothDoubleCompact(block, 15, 254, 16)
        assertEquals(142, report.size)
        assertEquals(0x32, report[0].toInt() and 255)
        assertEquals(0xf0, report[1].toInt() and 255)
        assertEquals(0x66, report[4].toInt() and 255)
        assertEquals(254, report[7].toInt() and 255)
        assertEquals(0xd2, report[8].toInt() and 255)
        assertEquals(64, report[9].toInt() and 255)
        assertArrayEquals(block, report.copyOfRange(10,138))
        val crc = java.util.zip.CRC32().apply { update(0xa2); update(report,0,138) }.value
        val actual = (0..3).fold(0L) { v,i -> v or ((report[138+i].toLong() and 255) shl (i*8)) }
        assertEquals(crc, actual)
    }

	@Test
	fun reportHasUsbIdAndSize()
	{
		val report = OutputReportBuilder.triggerEffects(null, null)
		assertEquals(63, report.size)
		assertEquals(0x02, report[0].toInt())
		assertTrue(report.drop(1).all { it.toInt() == 0 })
	}

	@Test
	fun rightTriggerGoesAtCommonOffset10()
	{
		val report = OutputReportBuilder.triggerEffects(null, TriggerEffect.CONSTANT_RESISTANCE)
		assertEquals(0x04, report[1].toInt()) // solo el bit del derecho
		assertEquals(0x01, report[1 + 10].toInt()) // modo
		assertEquals(0, report[1 + 11].toInt())
		assertEquals(110, report[1 + 12].toInt())
		// el izquierdo (offset 21) queda intacto
		assertTrue((1 + 21..1 + 31).all { report[it].toInt() == 0 })
	}

	@Test
	fun leftTriggerGoesAtCommonOffset21()
	{
		val report = OutputReportBuilder.triggerEffects(TriggerEffect.PULSE, null)
		assertEquals(0x08, report[1].toInt())
		assertEquals(0x06, report[1 + 21].toInt())
		assertEquals(15, report[1 + 22].toInt())
		assertEquals(63, report[1 + 23].toInt())
		assertEquals(128, report[1 + 24].toInt() and 0xff)
		assertTrue((1 + 10..1 + 20).all { report[it].toInt() == 0 })
	}

	@Test
	fun bothTriggersSetBothBits()
	{
		val report = OutputReportBuilder.triggerEffects(TriggerEffect.CLEAR, TriggerEffect.CLEAR)
		assertEquals(0x0c, report[1].toInt())
		assertEquals(0x05, report[1 + 10].toInt())
		assertEquals(0x05, report[1 + 21].toInt())
	}

	@Test
	fun triggerEffectBlocksDoNotOverlapOtherFields()
	{
		// El último byte del efecto izquierdo es el offset 31; el siguiente campo definido empieza en 32.
		val report = OutputReportBuilder.triggerEffects(TriggerEffect.of(0x01, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10), null)
		assertEquals(10, report[1 + 31].toInt())
		assertEquals(0, report[1 + 32].toInt())
	}

	@Test
	fun bluetoothReportLayoutAndCrc()
	{
		val report = OutputReportBuilder.triggerEffectsBluetooth(TriggerEffect.PULSE, TriggerEffect.CONSTANT_RESISTANCE, sequence = 3)
		assertEquals(78, report.size)
		assertEquals(0x31, report[0].toInt())
		assertEquals(0x30, report[1].toInt() and 0xff) // secuencia 3 en el nibble alto
		assertEquals(0x10, report[2].toInt())
		assertEquals(0x0c, report[3].toInt()) // ambos gatillos
		assertEquals(0x01, report[3 + 10].toInt()) // derecho: resistencia constante
		assertEquals(110, report[3 + 12].toInt())
		assertEquals(0x06, report[3 + 21].toInt()) // izquierdo: pulso
		// CRC-32 sobre 0xA2 + los primeros 74 bytes, little-endian al final.
		val crc = java.util.zip.CRC32().also { it.update(0xA2); it.update(report, 0, 74) }.value
		val stored = (0 until 4).sumOf { (report[74 + it].toLong() and 0xff) shl (8 * it) }
		assertEquals(crc, stored)
	}

	@Test
	fun rumbleSetsMotorsAndFlags()
	{
		val report = OutputReportBuilder.outputBluetooth(null, null, rumble = 200, sequence = 0)
		assertEquals(0x02, report[3].toInt()) // HAPTICS_SELECT, sin bits de gatillo
		assertEquals(200, report[3 + 2].toInt() and 0xff) // motor derecho
		assertEquals(200, report[3 + 3].toInt() and 0xff) // motor izquierdo
		assertEquals(0x04, report[3 + 38].toInt()) // COMPATIBLE_VIBRATION2
		val crc = java.util.zip.CRC32().also { it.update(0xA2); it.update(report, 0, 74) }.value
		val stored = (0 until 4).sumOf { (report[74 + it].toLong() and 0xff) shl (8 * it) }
		assertEquals(crc, stored)
	}

	@Test
	fun rumbleAndTriggersShareOneReport()
	{
		val report = OutputReportBuilder.outputBluetooth(TriggerEffect.PULSE, TriggerEffect.CONSTANT_RESISTANCE, rumble = 255)
		assertEquals(0x0e, report[3].toInt()) // triggers 0x0c | haptics select 0x02
		assertEquals(0x01, report[3 + 10].toInt())
		assertEquals(0x06, report[3 + 21].toInt())
		assertEquals(255, report[3 + 2].toInt() and 0xff)
	}

	@Test
	fun rumbleCanDriveBothMotorsSeparatelyWithoutPowerOverride()
	{
		val report = OutputReportBuilder.outputBluetooth(null, null, rumble = 220, sequence = 0, rumbleRight = 60)
		assertEquals(220, report[3 + 3].toInt() and 0xff) // heavy (left) motor
		assertEquals(60, report[3 + 2].toInt() and 0xff) // light (right) motor
		assertEquals(0, report[3 + 1].toInt() and 0x40) // keep firmware power policy
		assertEquals(0, report[3 + 36].toInt()) // level 0 = no power reduction
		val crc = java.util.zip.CRC32().also { it.update(0xA2); it.update(report, 0, 74) }.value
		val stored = (0 until 4).sumOf { (report[74 + it].toLong() and 0xff) shl (8 * it) }
		assertEquals(crc, stored)
	}

    @Test fun naturalRumbleBytesAndFlagsOnBothFirmwareModes() {
        for(v2 in listOf(false, true)) for(i in 0..255) {
            val r = OutputReportBuilder.outputBluetooth(null, null, FeedbackIntensity.DEFAULT.shape(i), rumbleRight = 255-i, vibrationV2 = v2)
            assertEquals(i, r[6].toInt() and 255)
            assertEquals(255-i, r[5].toInt() and 255)
            assertEquals(if(v2) 2 else 3, r[3].toInt() and 255)
            assertEquals(if(v2) 4 else 0, r[41].toInt() and 255)
        }
        for(v2 in listOf(false,true)) {
            val stop = OutputReportBuilder.outputBluetooth(null,null,0,rumbleRight=0,vibrationV2=v2)
            assertEquals(0, stop[5].toInt()); assertEquals(0, stop[6].toInt())
        }
        assertTrue(CompatibleVibration.supportsV2(true,null))
        assertFalse(CompatibleVibration.supportsV2(false,null))
        assertFalse(CompatibleVibration.supportsV2(false,0x0214))
        assertTrue(CompatibleVibration.supportsV2(false,0x0215))
        val fw = ByteArray(64).apply { this[0]=0x20; this[44]=0x15; this[45]=2 }
        val crc = java.util.zip.CRC32().also { it.update(0xA3); it.update(fw,0,60) }.value
        for(i in 0..3) fw[60+i]=(crc shr (8*i)).toByte()
        assertEquals(0x0215, CompatibleVibration.featureVersion(fw))
        fw[44]=0
        assertNull(CompatibleVibration.featureVersion(fw))
    }

	@Test
	fun noRumbleLeavesMotorsUntouched()
	{
		val report = OutputReportBuilder.outputBluetooth(TriggerEffect.CLEAR, TriggerEffect.CLEAR, rumble = null)
		assertEquals(0, report[3 + 2].toInt())
		assertEquals(0, report[3 + 38].toInt())
		assertEquals(0x0c, report[3].toInt())
	}

	@Test
	fun hapticsReportLayoutAndCrc()
	{
		val block = ByteArray(128) { (it - 64).toByte() }
		val report = OutputReportBuilder.hapticsBluetooth(block, sequence = 5, packetCounter = 0x22)
		assertEquals(547, report.size)
		assertEquals(0x39, report[0].toInt())
		assertEquals(0x50, report[1].toInt() and 0xff)
		assertEquals(0x91, report[2].toInt() and 0xff)
		assertEquals(6, report[3].toInt())
		assertEquals(0x7E, report[4].toInt())
		assertEquals(48, report[5].toInt())
		assertEquals(48, report[8].toInt())
		assertEquals(0x22, report[9].toInt())
		assertEquals(0xD2, report[10].toInt() and 0xff)
		assertEquals(64, report[11].toInt())
		assertEquals(block.toList(), report.copyOfRange(12, 140).toList())
		assertTrue(report.copyOfRange(140, 543).all { it.toInt() == 0 })
		val crc = java.util.zip.CRC32().also { it.update(0xA2); it.update(report, 0, 543) }.value
		val stored = (0 until 4).sumOf { (report[543 + it].toLong() and 0xff) shl (8 * it) }
		assertEquals(crc, stored)
	}
    @Test fun singleBlockMatchesProtocolReferenceAndCrc() {
        val report = OutputReportBuilder.hapticsBluetoothSingle(ByteArray(64),0,0,255)
        assertEquals(142,report.size)
        assertEquals(listOf(0x32,0,0x91,7,0xfe,0,0,0,0,255,0,0x92,64), report.take(13).map { it.toInt() and 255 })
        assertEquals(listOf(0x96,0x0c,0xe2,0x26),report.takeLast(4).map { it.toInt() and 255 })
        val pcm = ByteArray(64) { (it - 32).toByte() }
        val r = OutputReportBuilder.hapticsBluetoothSingle(pcm,15,255,16)
        assertEquals(0xf0,r[1].toInt() and 255)
        assertEquals(255,r[10].toInt() and 255)
        assertTrue(pcm.contentEquals(r.copyOfRange(13,77)))
    }

    @Test fun audioModeAndAdaptiveTriggersNeverSelectMotorEmulation() {
        for(v2 in listOf(false,true)) {
            val release = OutputReportBuilder.outputBluetooth(TriggerEffect.PULSE,TriggerEffect.CONSTANT_RESISTANCE,0,
                rumbleRight=0,vibrationV2=v2,releaseToAudio=true)
            assertEquals(0x0c,release[3].toInt() and 255)
            assertEquals(0,release[41].toInt() and 4)
            assertEquals(0x01,release[13].toInt())
            assertEquals(0x06,release[24].toInt())
            val state = OutputReportBuilder.hapticsStateBluetooth(1,true)
            assertEquals(0,state[3].toInt() and 3)
            assertEquals(0,state[41].toInt() and 4)
        }
    }

    @Test fun hdClassicStopNeverKeepsCompatibleVibrationSelected() {
        val report = OutputReportBuilder.outputBluetooth(TriggerEffect.CLEAR, TriggerEffect.CLEAR, 0,
            rumbleRight = 0, releaseToAudio = true)
        assertEquals(0, report[3].toInt() and 3)
        assertEquals(0, report[3 + OutputReportBuilder.OFFSET_ENABLE_BITS_3].toInt() and 4)
        assertEquals(12, report[3].toInt() and 12)
        val state = OutputReportBuilder.hapticsStateBluetooth(1, restoreAudio = true)
        assertEquals(0, state[3].toInt() and 3)
    }
}
