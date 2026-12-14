// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.touchcontrols

import com.hdrdualcontroller.app.lib.ControllerState
import kotlin.math.PI
import kotlin.math.atan2

enum class DPadDirection
{
	LEFT, RIGHT, UP, DOWN, LEFT_UP, RIGHT_UP, LEFT_DOWN, RIGHT_DOWN;

	val isDiagonal get() = when(this)
	{
		LEFT_UP, RIGHT_UP, LEFT_DOWN, RIGHT_DOWN -> true
		else -> false
	}
}

/** NIXANI: the pure geometry and button mapping of [DPadView], extracted so it can be unit tested. */
object DPadMath
{
	/** Radius (fraction of the whole D-pad radius) of the dead zone in the centre that keeps the previous direction. */
	const val DEADZONE = 0.3f

	val ALL_MASK = ControllerState.BUTTON_DPAD_LEFT or ControllerState.BUTTON_DPAD_RIGHT or
		ControllerState.BUTTON_DPAD_UP or ControllerState.BUTTON_DPAD_DOWN

	fun directionForPosition(position: Vector, width: Float, height: Float): DPadDirection
	{
		val dir = (position / Vector(width, height) - 0.5f) * 2.0f
		val angleSection = PI.toFloat() * 2.0f / 8.0f
		val angle = atan2(dir.x, dir.y) + PI + angleSection * 0.5f
		return when
		{
			angle < 1.0f * angleSection -> DPadDirection.UP
			angle < 2.0f * angleSection -> DPadDirection.LEFT_UP
			angle < 3.0f * angleSection -> DPadDirection.LEFT
			angle < 4.0f * angleSection -> DPadDirection.LEFT_DOWN
			angle < 5.0f * angleSection -> DPadDirection.DOWN
			angle < 6.0f * angleSection -> DPadDirection.RIGHT_DOWN
			angle < 7.0f * angleSection -> DPadDirection.RIGHT
			angle < 8.0f * angleSection -> DPadDirection.RIGHT_UP
			else -> DPadDirection.UP
		}
	}

	/** New direction for a finger at [position] (null = finger lifted) given the [previous] direction. */
	fun nextState(position: Vector?, width: Float, height: Float, previous: DPadDirection?): DPadDirection?
	{
		if(position == null)
			return null
		val xFrac = 2.0f * (position.x / width - 0.5f)
		val yFrac = 2.0f * (position.y / height - 0.5f)
		val radiusSq = xFrac * xFrac + yFrac * yFrac
		return if(radiusSq < DEADZONE * DEADZONE && previous != null) previous else directionForPosition(position, width, height)
	}

	/** Hat axes (AXIS_HAT_X / AXIS_HAT_Y) of a physical controller to D-pad button bits. */
	fun hatButtons(hatX: Float, hatY: Float): UInt =
		(if(hatX > 0.5f) ControllerState.BUTTON_DPAD_RIGHT else 0U) or
			(if(hatX < -0.5f) ControllerState.BUTTON_DPAD_LEFT else 0U) or
			(if(hatY > 0.5f) ControllerState.BUTTON_DPAD_DOWN else 0U) or
			(if(hatY < -0.5f) ControllerState.BUTTON_DPAD_UP else 0U)

	fun buttons(direction: DPadDirection?): UInt = when(direction)
	{
		DPadDirection.UP -> ControllerState.BUTTON_DPAD_UP
		DPadDirection.DOWN -> ControllerState.BUTTON_DPAD_DOWN
		DPadDirection.LEFT -> ControllerState.BUTTON_DPAD_LEFT
		DPadDirection.RIGHT -> ControllerState.BUTTON_DPAD_RIGHT
		DPadDirection.LEFT_UP -> ControllerState.BUTTON_DPAD_LEFT or ControllerState.BUTTON_DPAD_UP
		DPadDirection.LEFT_DOWN -> ControllerState.BUTTON_DPAD_LEFT or ControllerState.BUTTON_DPAD_DOWN
		DPadDirection.RIGHT_UP -> ControllerState.BUTTON_DPAD_RIGHT or ControllerState.BUTTON_DPAD_UP
		DPadDirection.RIGHT_DOWN -> ControllerState.BUTTON_DPAD_RIGHT or ControllerState.BUTTON_DPAD_DOWN
		null -> 0U
	}
}
