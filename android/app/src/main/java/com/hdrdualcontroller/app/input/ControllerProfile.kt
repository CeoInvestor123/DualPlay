// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.input

import com.hdrdualcontroller.app.dualsense.DualSenseEdge
import com.hdrdualcontroller.app.lib.ControllerState
import kotlin.math.sqrt

/** Kind of physical controller; each one keeps its own [ControllerProfile] and its own button names. */
enum class ControllerLayout
{
	PLAYSTATION, XBOX, SWITCH, OTHER;

	companion object
	{
		fun detect(vendorId: Int, productId: Int, name: String?): ControllerLayout
		{
			val n = name ?: ""
			return when
			{
				vendorId == 0x045e || n.contains("Xbox", true) -> XBOX // before the PlayStation rule: "Xbox Wireless Controller"
				vendorId == 0x054c || n.contains("DualSense", true) || n.contains("DualShock", true) || n.trim().equals("Wireless Controller", true) -> PLAYSTATION
				vendorId == 0x057e || n.contains("Pro Controller", true) || n.contains("Joy-Con", true) || n.contains("Nintendo", true) -> SWITCH
				else -> OTHER
			}
		}

		fun parse(text: String?): ControllerLayout? = entries.firstOrNull { it.name == text }
	}
}

/**
 * A physical button of the controller, named by the PlayStation button it normally is (Android already reports a PlayStation, Xbox or
 * Switch pad in this positional order: south = CROSS, east = MOON, ...). The first 18 are the buttons Android delivers as key and
 * motion events ([ps] is their [PsButton]); the others are read from the controller's HID input report ([polledBit], see
 * [DualSenseEdge]): the Mute button of a DualSense and the Edge's back buttons and Fn buttons. The default target is the button
 * itself, and None for the polled ones.
 */
enum class MapSource(val ps: PsButton?, val polledBit: Int = 0)
{
	CROSS(PsButton.CROSS), MOON(PsButton.MOON), BOX(PsButton.BOX), PYRAMID(PsButton.PYRAMID),
	L1(PsButton.L1), R1(PsButton.R1), L2(PsButton.L2), R2(PsButton.R2),
	L3(PsButton.L3), R3(PsButton.R3),
	DPAD_UP(PsButton.DPAD_UP), DPAD_DOWN(PsButton.DPAD_DOWN), DPAD_LEFT(PsButton.DPAD_LEFT), DPAD_RIGHT(PsButton.DPAD_RIGHT),
	SHARE(PsButton.SHARE), OPTIONS(PsButton.OPTIONS), TOUCHPAD(PsButton.TOUCHPAD), PS(PsButton.PS),
	MUTE(null, DualSenseEdge.MUTE_BIT),
	EDGE_RIGHT_BACK(null, DualSenseEdge.Button.RIGHT_PADDLE.bit),
	EDGE_LEFT_BACK(null, DualSenseEdge.Button.LEFT_PADDLE.bit),
	EDGE_RIGHT_FN(null, DualSenseEdge.Button.RIGHT_FN.bit),
	EDGE_LEFT_FN(null, DualSenseEdge.Button.LEFT_FN.bit);

	val defaultTarget: PsButton? get() = ps

	val isPolled get() = polledBit != 0
	val isEdgeOnly get() = polledBit != 0 && polledBit != DualSenseEdge.MUTE_BIT

	companion object
	{
		fun forPolledButton(button: DualSenseEdge.Button): MapSource = entries.first { it.polledBit == button.bit }
	}
}

/**
 * The mapping and options of one [ControllerLayout]. It only ever acts on the PHYSICAL controller state ([remap]); the
 * on-screen touch controls are merged in afterwards and are never remapped.
 *
 * [remap] is a pure function of the controller state as it is right now, so a changed mapping applies at once, also mid-game, and a
 * remapped button releases exactly when its source releases (nothing is latched, whatever the mapping was when it was pressed).
 *
 * Sticks: dead zone per physical stick first, then the up/down flip of that physical stick, then the optional swap of the two sticks.
 */
class ControllerProfile(
	private val targets: Map<MapSource, PsButton?> = emptyMap(),
	val swapSticks: Boolean = false,
	val flipLeftY: Boolean = false,
	val flipRightY: Boolean = false,
	/** percent of full deflection, 0..30 */
	val deadZoneLeft: Int = 0,
	val deadZoneRight: Int = 0,
	val touchpadPressOnly: Boolean = false,
	val sensitivityLeft: Int = 100,
	val sensitivityRight: Int = 100)
{
	/** Target of [source]; null = Nothing. */
	fun target(source: MapSource): PsButton? = if(source in targets) targets[source] else source.defaultTarget

	fun withTarget(source: MapSource, target: PsButton?): ControllerProfile =
		copy(targets = if(target == source.defaultTarget) targets - source else targets + (source to target))

	val remappedCount get() = targets.size

	/** True when no target differs from the default and no option is set. */
	val isDefault get() = targets.isEmpty() && !swapSticks && !flipLeftY && !flipRightY && deadZoneLeft == 0 && deadZoneRight == 0 && !touchpadPressOnly && sensitivityLeft == 100 && sensitivityRight == 100

	/** Whether the polled buttons (Mute, Edge extras) have to be read from the controller's HID report. */
	val needsPolling get() = MapSource.entries.any { it.isPolled && target(it) != null }
	val needsEdgePolling get() = MapSource.entries.any { it.isEdgeOnly && target(it) != null }

	fun copy(
		targets: Map<MapSource, PsButton?> = this.targets,
		swapSticks: Boolean = this.swapSticks,
		flipLeftY: Boolean = this.flipLeftY,
		flipRightY: Boolean = this.flipRightY,
		deadZoneLeft: Int = this.deadZoneLeft,
		deadZoneRight: Int = this.deadZoneRight,
		touchpadPressOnly: Boolean = this.touchpadPressOnly,
		sensitivityLeft: Int = this.sensitivityLeft,
		sensitivityRight: Int = this.sensitivityRight) =
		ControllerProfile(targets, swapSticks, flipLeftY, flipRightY, deadZoneLeft.coerceIn(0, MAX_DEAD_ZONE), deadZoneRight.coerceIn(0, MAX_DEAD_ZONE), touchpadPressOnly, sensitivityLeft.coerceIn(50, 150), sensitivityRight.coerceIn(50, 150))

	/**
	 * [physical]: the merged state of the physical controller (key, motion and touchpad events). [polledBits]: the extra buttons read
	 * from the HID report ([MapSource.polledBit]). Returns the state to send for the physical side.
	 */
	fun remap(physical: ControllerState, polledBits: Int = 0): ControllerState
	{
		var buttons = 0U
		var l2 = 0
		var r2 = 0
		fun press(target: PsButton?, analog: Int)
		{
			if(target == null)
				return
			when(target.analogTrigger)
			{
				1 -> l2 = maxOf(l2, analog)
				2 -> r2 = maxOf(r2, analog)
				else -> buttons = buttons or target.mask
			}
		}
		for(source in MapSource.entries)
		{
			val target = target(source) ?: continue
			val ps = source.ps
			if(ps == null)
			{
				if(polledBits and source.polledBit != 0)
					press(target, FULL)
			}
			else if(ps.analogTrigger == 1 || ps.analogTrigger == 2)
			{
				val value = (if(ps.analogTrigger == 1) physical.l2State else physical.r2State).toInt()
				if(target.analogTrigger != 0) press(target, value) else if(value >= ANALOG_PRESS) press(target, FULL)
			}
			else if(physical.buttons and ps.mask != 0U)
				press(target, FULL)
		}

		var (lx, ly) = deadZone(physical.leftX.toInt(), physical.leftY.toInt(), deadZoneLeft)
		var (rx, ry) = deadZone(physical.rightX.toInt(), physical.rightY.toInt(), deadZoneRight)
		val left = applySensitivity(lx, ly, sensitivityLeft); lx = left.first; ly = left.second
		val right = applySensitivity(rx, ry, sensitivityRight); rx = right.first; ry = right.second
		if(flipLeftY) ly = flip(ly)
		if(flipRightY) ry = flip(ry)
		if(swapSticks)
		{
			val tx = lx; val ty = ly
			lx = rx; ly = ry; rx = tx; ry = ty
		}
		return physical.copy(
			buttons = buttons,
			l2State = l2.coerceIn(0, 255).toUByte(),
			r2State = r2.coerceIn(0, 255).toUByte(),
			leftX = lx.toShort(), leftY = ly.toShort(), rightX = rx.toShort(), rightY = ry.toShort(),
			touches = if(touchpadPressOnly) ControllerState().touches else physical.touches)
	}

	/** `CROSS=MOON;MUTE=NONE;@swap=1;@dzl=10`; only what differs from the defaults is written. */
	fun serialize(): String
	{
		val parts = ArrayList<String>()
		for(source in MapSource.entries)
			if(source in targets)
				parts += source.name + "=" + (targets[source]?.name ?: NONE)
		if(swapSticks) parts += "@swap=1"
		if(flipLeftY) parts += "@flipl=1"
		if(flipRightY) parts += "@flipr=1"
		if(deadZoneLeft != 0) parts += "@dzl=$deadZoneLeft"
		if(deadZoneRight != 0) parts += "@dzr=$deadZoneRight"
		if(touchpadPressOnly) parts += "@tp=1"
		if(sensitivityLeft != 100) parts += "@sl=$sensitivityLeft"
		if(sensitivityRight != 100) parts += "@sr=$sensitivityRight"
		return parts.joinToString(";")
	}

	companion object
	{
		const val MAX_DEAD_ZONE = 30
		const val NONE = "NONE"
		private const val FULL = 255
		/** An analog trigger counts as a press of a digital button from about 12% travel. */
		private const val ANALOG_PRESS = 30

		fun parse(text: String?): ControllerProfile
		{
			val targets = LinkedHashMap<MapSource, PsButton?>()
			var swap = false; var flipL = false; var flipR = false; var dzl = 0; var dzr = 0; var tp = false; var sl = 100; var sr = 100
			for(part in (text ?: "").split(';'))
			{
				val kv = part.split('=')
				val key = kv.getOrNull(0)?.trim() ?: continue
				val value = kv.getOrNull(1)?.trim() ?: continue
				when(key)
				{
					"@swap" -> swap = value == "1"
					"@flipl" -> flipL = value == "1"
					"@flipr" -> flipR = value == "1"
					"@dzl" -> dzl = value.toIntOrNull() ?: 0
					"@dzr" -> dzr = value.toIntOrNull() ?: 0
					"@tp" -> tp = value == "1"
					"@sl" -> sl = value.toIntOrNull() ?: 100
					"@sr" -> sr = value.toIntOrNull() ?: 100
					else ->
					{
						val source = MapSource.entries.firstOrNull { it.name == key } ?: continue
						val target = if(value == NONE) null else (PsButton.entries.firstOrNull { it.name == value } ?: continue)
						if(target != source.defaultTarget)
							targets[source] = target
					}
				}
			}
			return ControllerProfile(targets, swap, flipL, flipR, dzl.coerceIn(0, MAX_DEAD_ZONE), dzr.coerceIn(0, MAX_DEAD_ZONE), tp, sl.coerceIn(50, 150), sr.coerceIn(50, 150))
		}

		private const val STICK_MAX = 32767

		/** Radial dead zone of [percent] %, rescaled so the stick still reaches full deflection. */
		fun deadZone(x: Int, y: Int, percent: Int): Pair<Int, Int>
		{
			if(percent <= 0)
				return x to y
			val magnitude = sqrt((x.toDouble() * x + y.toDouble() * y)) / STICK_MAX
			val dz = percent / 100.0
			if(magnitude <= dz)
				return 0 to 0
			val scale = ((magnitude - dz) / (1.0 - dz)) / magnitude
			return (x * scale).toInt().coerceIn(-STICK_MAX, STICK_MAX) to (y * scale).toInt().coerceIn(-STICK_MAX, STICK_MAX)
		}

		/** Adjust the center response while keeping full travel, direction and zero unchanged. */
        fun applySensitivity(x: Int, y: Int, percent: Int): Pair<Int, Int> {
            val gain = percent.coerceIn(50, 150) / 100.0
            if (gain == 1.0 || (x == 0 && y == 0)) return x to y
            val magnitude = sqrt(x.toDouble() * x + y.toDouble() * y) / STICK_MAX
            if (magnitude >= 1.0) return x to y
            val scale = 1.0 + (gain - 1.0) * (1.0 - magnitude)
            return (x * scale).toInt().coerceIn(-STICK_MAX, STICK_MAX) to
                (y * scale).toInt().coerceIn(-STICK_MAX, STICK_MAX)
        }

        private fun flip(v: Int) = (-v).coerceIn(-STICK_MAX, STICK_MAX)
	}
}
