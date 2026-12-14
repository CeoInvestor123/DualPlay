// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import com.hdrdualcontroller.app.lib.ControllerState

/**
 * NIXANI: DualSense Edge (Sony VID 0x054C, PID 0x0DF2) extra inputs: Fn buttons and back paddles.
 *
 * Layout, confirmed against SDL (src/joystick/hidapi/SDL_hidapi_ps5.c, HIDAPI_DriverPS5_HandleStatePacketCommon, added in
 * SDL commit 9339085 "Added support for the DualSense Edge paddles"): the common input report is
 *   0 left stick X, 1 left stick Y, 2 right stick X, 3 right stick Y, 4 L2, 5 R2, 6 counter, 7..10 buttons[4], 11..14 sequence ...
 * and the extra buttons live in buttons[2] (common offset 9), next to PS (0x01), touchpad click (0x02) and mic mute (0x04):
 *   0x10 left Fn, 0x20 right Fn, 0x40 left back paddle, 0x80 right back paddle.
 * The common report starts at byte 1 of USB report 0x01 and at byte 2 of Bluetooth report 0x31 (SDL passes &data[2] for 0x31;
 * the same offsets the battery parser uses: status0 = common 52), so buttons[2] is report byte 10 (USB) or 11 (Bluetooth).
 * The Linux hid-playstation driver does not expose these bits, and the HID report descriptor does not declare them as buttons,
 * which is why Android does not turn them into key events and the report has to be read directly.
 */
object DualSenseEdge
{
	const val VENDOR_SONY = 0x054c
	const val PRODUCT_EDGE = 0x0df2

	const val REPORT_USB = 0x01
	const val REPORT_BT = 0x31

	/** Index of buttons[2] inside the report (report id included). */
	const val BUTTONS2_INDEX_USB = 10
	const val BUTTONS2_INDEX_BT = 11

	enum class Button(val bit: Int)
	{
		LEFT_FN(0x10),
		RIGHT_FN(0x20),
		LEFT_PADDLE(0x40),
		RIGHT_PADDLE(0x80)
	}

	/** Bits of the four extra buttons (buttons[2] & 0xF0). */
	const val ALL_BITS = 0xF0

	/** buttons[2] bit 0x04: the microphone mute button, on every DualSense (SDL: SDL_GAMEPAD_BUTTON_PS5_MICROPHONE). */
	const val MUTE_BIT = 0x04

	/** Everything this app reads from buttons[2] beyond what Android reports as key events. */
	const val POLLED_BITS = ALL_BITS or MUTE_BIT

	const val PRODUCT_DUALSENSE = 0x0ce6

	fun isDualSense(vendorId: Int, productId: Int, name: String?): Boolean =
		isEdge(vendorId, productId, name) || (vendorId == VENDOR_SONY && productId == PRODUCT_DUALSENSE) || (name?.contains("DualSense", ignoreCase = true) == true)

	fun isEdge(vendorId: Int, productId: Int, name: String?): Boolean =
		(vendorId == VENDOR_SONY && productId == PRODUCT_EDGE) || (name?.contains("DualSense Edge", ignoreCase = true) == true)

	/** Bit mask of the polled buttons (Edge extras 0xF0 and mute 0x04, a union of [MapSource.polledBit]) that are down in a report that starts with its report id, or null. */
	fun parse(report: ByteArray?): Int?
	{
		if(report == null || report.isEmpty())
			return null
		val id = report[0].toInt() and 0xFF
		val index = when(id)
		{
			REPORT_BT -> if(report.size >= 57) BUTTONS2_INDEX_BT else return null
			REPORT_USB -> if(report.size >= 55) BUTTONS2_INDEX_USB else return null // 10-byte Bluetooth "simple" 0x01 reports are rejected
			else -> return null
		}
		return (report[index].toInt() and 0xFF) and POLLED_BITS
	}

	/** Same as [parse] for a report that arrived without its report id byte. */
	fun parse(report: ByteArray?, expectedId: Int): Int?
	{
		if(report == null || report.isEmpty())
			return null
		if((report[0].toInt() and 0xFF) == expectedId && report.size >= 55)
			return parse(report)
		return parse(byteArrayOf(expectedId.toByte()) + report)
	}

	/**
	 * NIXANI v34: the whole controller state (sticks, triggers, D-pad, face buttons, shoulders, Create/Options, L3/R3, PS, touchpad click)
	 * from an input report, for when the stream window is not the focused one (picture-in-picture) and Android therefore delivers
	 * the controller's key and joystick events to another app. Same layout as above: common offset 1 (USB) or 2 (Bluetooth 0x31),
	 * then LX LY RX RY L2 R2 counter and buttons[0..3]; buttons[0] = D-pad hat (low nibble, 8 = none) + square/cross/circle/triangle,
	 * buttons[1] = L1 R1 L2 R2 create options L3 R3, buttons[2] = PS touchpad mute + the Edge extras. Edge extras and Mute are NOT
	 * included here (they go through [parse] and the button mapping). Returns null for a report that is not usable.
	 */
	fun parseState(report: ByteArray?, expectedId: Int): ControllerState?
	{
		if(report == null || report.isEmpty())
			return null
		val full = if((report[0].toInt() and 0xFF) == expectedId && report.size >= 55) report else byteArrayOf(expectedId.toByte()) + report
		val c = when(full[0].toInt() and 0xFF)
		{
			REPORT_BT -> if(full.size >= 57) 2 else return null
			REPORT_USB -> if(full.size >= 55) 1 else return null
			else -> return null
		}
		fun u(i: Int) = full[c + i].toInt() and 0xFF
		fun axis(v: Int): Short = ((v - 128) * 257).coerceIn(-32767, 32767).toShort()
		val b0 = u(7)
		val b1 = u(8)
		val b2 = u(9)
		var buttons = when(b0 and 0x0F)
		{
			0 -> ControllerState.BUTTON_DPAD_UP
			1 -> ControllerState.BUTTON_DPAD_UP or ControllerState.BUTTON_DPAD_RIGHT
			2 -> ControllerState.BUTTON_DPAD_RIGHT
			3 -> ControllerState.BUTTON_DPAD_RIGHT or ControllerState.BUTTON_DPAD_DOWN
			4 -> ControllerState.BUTTON_DPAD_DOWN
			5 -> ControllerState.BUTTON_DPAD_DOWN or ControllerState.BUTTON_DPAD_LEFT
			6 -> ControllerState.BUTTON_DPAD_LEFT
			7 -> ControllerState.BUTTON_DPAD_LEFT or ControllerState.BUTTON_DPAD_UP
			else -> 0U
		}
		if(b0 and 0x10 != 0) buttons = buttons or ControllerState.BUTTON_BOX
		if(b0 and 0x20 != 0) buttons = buttons or ControllerState.BUTTON_CROSS
		if(b0 and 0x40 != 0) buttons = buttons or ControllerState.BUTTON_MOON
		if(b0 and 0x80 != 0) buttons = buttons or ControllerState.BUTTON_PYRAMID
		if(b1 and 0x01 != 0) buttons = buttons or ControllerState.BUTTON_L1
		if(b1 and 0x02 != 0) buttons = buttons or ControllerState.BUTTON_R1
		if(b1 and 0x10 != 0) buttons = buttons or ControllerState.BUTTON_SHARE
		if(b1 and 0x20 != 0) buttons = buttons or ControllerState.BUTTON_OPTIONS
		if(b1 and 0x40 != 0) buttons = buttons or ControllerState.BUTTON_L3
		if(b1 and 0x80 != 0) buttons = buttons or ControllerState.BUTTON_R3
		if(b2 and 0x01 != 0) buttons = buttons or ControllerState.BUTTON_PS
		if(b2 and 0x02 != 0) buttons = buttons or ControllerState.BUTTON_TOUCHPAD
		return ControllerState(
			buttons = buttons, l2State = u(4).toUByte(), r2State = u(5).toUByte(),
			leftX = axis(u(0)), leftY = axis(u(1)), rightX = axis(u(2)), rightY = axis(u(3)))
	}

	/**
	 * NIXANI v37: the touchpad of the DualSense from its input report: the click (buttons[2] bit 0x02) and the two touch points.
	 * Layout from SDL (SDL_hidapi_ps5.c, PS5StatePacket_DS_t; common offsets, report id excluded): common 32 = touch 1 counter (bit 0x80
	 * set = finger lifted), 33..35 = touch 1 data, 36 = touch 2 counter, 37..39 = touch 2 data. Data: x = d[0] | (d[1] & 0x0F) << 8,
	 * y = d[1] >> 4 | d[2] << 4 (12 bits each, x 0..1919, y 0..~1070). The common block starts at byte 1 (USB 0x01) or 2 (Bluetooth 0x31).
	 */
	class TouchPoint(val down: Boolean, val id: Int, val x: Int, val y: Int)
	class TouchpadState(val click: Boolean, val points: List<TouchPoint>)

	fun parseTouchpad(report: ByteArray?, expectedId: Int): TouchpadState?
	{
		if(report == null || report.isEmpty())
			return null
		val full = if((report[0].toInt() and 0xFF) == expectedId && report.size >= 55) report else byteArrayOf(expectedId.toByte()) + report
		val c = when(full[0].toInt() and 0xFF)
		{
			REPORT_BT -> if(full.size >= 57) 2 else return null
			REPORT_USB -> if(full.size >= 55) 1 else return null
			else -> return null
		}
		fun u(i: Int) = full[c + i].toInt() and 0xFF
		fun point(counter: Int, d: Int): TouchPoint
		{
			val cnt = u(counter)
			val x = u(d) or ((u(d + 1) and 0x0F) shl 8)
			val y = (u(d + 1) shr 4) or (u(d + 2) shl 4)
			return TouchPoint(cnt and 0x80 == 0, cnt and 0x7F, x, y)
		}
		return TouchpadState(u(9) and 0x02 != 0, listOf(point(32, 33), point(36, 37)))
	}

	/** Scales a raw touchpad coordinate to the PlayStation touchpad range (0..size-1). */
	fun scaleTouch(value: Int, rawMax: Int, size: Int): Int = (value.toLong() * (size - 1) / rawMax).toInt().coerceIn(0, size - 1)

	const val TOUCH_RAW_MAX_X = 1919
	const val TOUCH_RAW_MAX_Y = 1079

	fun buttonsIn(bits: Int): List<Button> = Button.entries.filter { bits and it.bit != 0 }

	fun describeBits(bits: Int): String =
		(buttonsIn(bits).map { it.name } + (if(bits and MUTE_BIT != 0) listOf("MUTE") else emptyList())).joinToString("+").ifEmpty { "none" }

	/** Raw bytes the first few times, e.g. "DualSense Edge: report 0x31 (78 bytes) buttons[0..3]=08 00 41 00, extra bits=0x40 (LEFT_PADDLE)". */
	fun describe(report: ByteArray): String
	{
		val id = report[0].toInt() and 0xFF
		val start = if(id == REPORT_BT) BUTTONS2_INDEX_BT - 2 else BUTTONS2_INDEX_USB - 2
		val raw = if(report.size >= start + 4) (0 until 4).joinToString(" ") { String.format("%02x", report[start + it].toInt() and 0xFF) } else "?"
		val bits = parse(report)
		return "report 0x" + Integer.toHexString(id) + " (" + report.size + " bytes) buttons[0..3]=" + raw +
			", extra bits=" + (bits?.let { "0x" + Integer.toHexString(it) + " (" + describeBits(it) + ")" } ?: "unparsable")
	}
}
