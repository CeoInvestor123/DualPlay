// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

/**
 * NIXANI: DualSense card. Reads battery, charging and headphone jack state from a DualSense input report.
 *
 * Layout (Linux hid-playstation.c): the common input report starts at byte 1 for USB report 0x01 and at byte 2 for
 * Bluetooth report 0x31 (report id + one sequence/tag byte). status[0..2] sit 52 bytes into the common report, so:
 *   BT 0x31: status0 = byte 54 (battery level in the low nibble 0..10, charging state in the high nibble), status1 = byte 55
 *   USB 0x01: status0 = byte 53, status1 = byte 54
 * status1 bit 0 = headphones plugged into the 3.5 mm jack, bit 1 = headset mic plugged.
 */
object DualSenseStatusParser
{
	const val REPORT_USB = 0x01
	const val REPORT_BT = 0x31

	enum class Charge { DISCHARGING, CHARGING, FULL, ERROR, UNKNOWN }

	data class Status(
		val reportId: Int,
		val batteryLevel: Int,
		val batteryPercent: Int?,
		val charge: Charge,
		val headphonesPlugged: Boolean,
		val micPlugged: Boolean,
        val rawStatus0: Int = 0,
        val rawStatus1: Int = 0,
        val rawStatus2: Int = 0,
	)
	{
		val charging: Boolean get() = charge == Charge.CHARGING || charge == Charge.FULL
	}

	/** Parses a report that starts with its report id. Returns null if it is not a full DualSense input report. */
	fun parse(report: ByteArray?): Status?
	{
		if(report == null || report.isEmpty())
			return null
		val id = report[0].toInt() and 0xFF
		val status0Index = when(id)
		{
			REPORT_BT -> 54
			REPORT_USB -> 53
			else -> return null
		}
		// BT reports are 78 bytes (with CRC); USB full reports are 64 bytes.
		val minSize = if(id == REPORT_BT) 78 else 64
		if(report.size != minSize)
            return null
        if(id == REPORT_BT) {
            val crc = java.util.zip.CRC32()
            crc.update(0xA1)
            crc.update(report, 0, 74)
            var expected = 0L
            for(i in 0..3) expected = expected or ((report[74+i].toLong() and 255L) shl (8*i))
            if(crc.value != expected) return null
        }
		val status0 = report[status0Index].toInt() and 0xFF
		val status1 = report[status0Index + 1].toInt() and 0xFF
		val level = status0 and 0x0F
		val power = (status0 ushr 4) and 0x0F
		val charge = when(power)
		{
			0x0 -> Charge.DISCHARGING
			0x1 -> Charge.CHARGING
			0x2 -> Charge.FULL
			0xA, 0xB, 0xF -> Charge.ERROR
			else -> Charge.UNKNOWN
		}
		val percent = when(charge)
		{
			// Charging status never substitutes for the battery level nibble.
            Charge.FULL, Charge.DISCHARGING, Charge.CHARGING -> if(level <= 10) (level * 10 + 5).coerceAtMost(100) else null
			else -> null
		}
		return Status(
			reportId = id,
			batteryLevel = level,
			batteryPercent = percent,
			charge = charge,
			headphonesPlugged = (status1 and 0x01) != 0,
			micPlugged = (status1 and 0x02) != 0,
            rawStatus0 = status0, rawStatus1 = status1, rawStatus2 = report[status0Index+2].toInt() and 255,
		)
	}

    // Status diagnostics only; input parsing never depends on this CRC.
    fun invalidDetail(report: ByteArray, expectedId: Int): String {
        val full = if(report.size == 77 && expectedId == REPORT_BT) byteArrayOf(expectedId.toByte()) + report else report
        val detail = if(full.size == 78 && (full[0].toInt() and 255) == REPORT_BT) {
            val crc = java.util.zip.CRC32().apply { update(0xA1); update(full, 0, 74) }.value
            val actual = (0..3).fold(0L) { a, i -> a or ((full[74+i].toLong() and 255L) shl (8*i)) }
            "CRC expected=" + crc.toString(16) + " received=" + actual.toString(16)
        } else "unexpected framing"
        return detail + " bytes=" + full.joinToString(" ") { "%02x".format(it.toInt() and 255) }
    }

	/** Same as [parse], but accepts a report that arrived without its report id byte. */
	fun parse(report: ByteArray?, expectedId: Int): Status?
	{
		if(report == null || report.isEmpty())
			return null
		val size = if(expectedId == REPORT_BT) 78 else if(expectedId == REPORT_USB) 64 else return null
        if(report.size == size && (report[0].toInt() and 0xFF) == expectedId) return parse(report)
        if(report.size == size - 1) return parse(byteArrayOf(expectedId.toByte()) + report)
        return null
	}
}
