// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

import com.hdrdualcontroller.app.lib.ControllerState

/**
 * NIXANI: merging of the on-screen touch controls with the physical controller (DualSense, key and motion events).
 *
 * Several touch layers can be alive at once (the on-screen controls fragment and the touchpad-only fragment). Each one
 * reports its own state under its own source name, and the touch part is the merge of all of them. The final state sent to
 * the console is the physical state merged with the touch state: buttons are OR'ed, and every analog value (sticks,
 * L2/R2) takes whichever side has the larger magnitude. Both [ControllerState.or] and this class are pure Kotlin so the
 * rules can be unit tested.
 */
object InputMerge
{
	const val MODE_DESCRIPTION = "buttons OR'ed, sticks and triggers take the larger magnitude, touch and physical controller together"

	/** Physical controller state merged with the touch state. Motion and orientation come from the physical side. */
	fun merge(physical: ControllerState, touch: ControllerState): ControllerState = physical or touch

	private val BUTTON_NAMES = listOf(
		ControllerState.BUTTON_CROSS to "Cross",
		ControllerState.BUTTON_MOON to "Circle",
		ControllerState.BUTTON_BOX to "Square",
		ControllerState.BUTTON_PYRAMID to "Triangle",
		ControllerState.BUTTON_DPAD_LEFT to "D-pad left",
		ControllerState.BUTTON_DPAD_RIGHT to "D-pad right",
		ControllerState.BUTTON_DPAD_UP to "D-pad up",
		ControllerState.BUTTON_DPAD_DOWN to "D-pad down",
		ControllerState.BUTTON_L1 to "L1",
		ControllerState.BUTTON_R1 to "R1",
		ControllerState.BUTTON_L3 to "L3",
		ControllerState.BUTTON_R3 to "R3",
		ControllerState.BUTTON_OPTIONS to "Options",
		ControllerState.BUTTON_SHARE to "Create",
		ControllerState.BUTTON_TOUCHPAD to "Touchpad click",
		ControllerState.BUTTON_PS to "PS")

	/**
	 * Names of the controls that are pressed in [now] and were not in [before], in a fixed order: buttons, then L2, R2,
	 * left stick, right stick. Sticks count as "moved" once they leave the dead area (a quarter of full deflection).
	 */
	fun newlyPressed(before: ControllerState, now: ControllerState): List<String>
	{
		val names = ArrayList<String>()
		for((mask, name) in BUTTON_NAMES)
			if(now.buttons and mask != 0U && before.buttons and mask == 0U)
				names += name
		if(now.l2State > 0U && before.l2State == 0.toUByte()) names += "L2"
		if(now.r2State > 0U && before.r2State == 0.toUByte()) names += "R2"
		if(stickActive(now.leftX, now.leftY) && !stickActive(before.leftX, before.leftY)) names += "left stick"
		if(stickActive(now.rightX, now.rightY) && !stickActive(before.rightX, before.rightY)) names += "right stick"
		return names
	}

	private const val STICK_ACTIVE = Short.MAX_VALUE / 4

	private fun stickActive(x: Short, y: Short) =
		Math.abs(x.toInt()) > STICK_ACTIVE || Math.abs(y.toInt()) > STICK_ACTIVE

	/** Names of the controls that were pressed in [before] and are no longer pressed in [now]. */
	fun newlyReleased(before: ControllerState, now: ControllerState): List<String> = newlyPressed(now, before)

	/** One press or release of a control, with how long it had been held when it was released. */
	data class PressEvent(val name: String, val pressed: Boolean, val heldMs: Long)

	/**
	 * Turns a stream of merged states into press and release events. A single tap must give exactly one press and one
	 * release; a control that stays pressed gives no further events however often the same state is sent again.
	 */
	class PressTracker
	{
		private var last = ControllerState()
		private val pressedAt = HashMap<String, Long>()

		fun update(now: ControllerState, nowMs: Long): List<PressEvent>
		{
			val events = ArrayList<PressEvent>()
			for(name in newlyReleased(last, now))
				events += PressEvent(name, false, nowMs - (pressedAt.remove(name) ?: nowMs))
			for(name in newlyPressed(last, now))
			{
				pressedAt[name] = nowMs
				events += PressEvent(name, true, 0)
			}
			last = now
			return events
		}
	}

	/** Touch state per source name; [merged] is the merge of all of them. */
	class TouchSources
	{
		private val states = LinkedHashMap<String, ControllerState>()

		@Synchronized fun set(source: String, state: ControllerState) { states[source] = state }

		@Synchronized fun remove(source: String) { states.remove(source) }

		@Synchronized fun merged(): ControllerState
		{
			var result = ControllerState()
			for(s in states.values)
				result = result or s
			return result
		}

		@Synchronized fun sourceCount() = states.size

		/** Every source goes back to idle (stream paused, focus lost) without forgetting that it exists. */
		@Synchronized fun reset() { for(k in states.keys.toList()) states[k] = ControllerState() }
	}
}
