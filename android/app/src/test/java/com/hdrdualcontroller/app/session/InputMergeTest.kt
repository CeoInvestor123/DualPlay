// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

import com.hdrdualcontroller.app.lib.ControllerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InputMergeTest
{
	@Test fun touchAloneReachesTheConsole()
	{
		val touch = ControllerState(buttons = ControllerState.BUTTON_CROSS, leftX = 20000)
		val merged = InputMerge.merge(ControllerState(), touch)
		assertEquals(ControllerState.BUTTON_CROSS, merged.buttons)
		assertEquals(20000, merged.leftX.toInt())
	}

	@Test fun physicalAloneStillWorks()
	{
		val physical = ControllerState(buttons = ControllerState.BUTTON_L1, r2State = 200U)
		val merged = InputMerge.merge(physical, ControllerState())
		assertEquals(ControllerState.BUTTON_L1, merged.buttons)
		assertEquals(200.toUByte(), merged.r2State)
	}

	@Test fun buttonsAreOrdTogether()
	{
		val physical = ControllerState(buttons = ControllerState.BUTTON_MOON or ControllerState.BUTTON_DPAD_UP)
		val touch = ControllerState(buttons = ControllerState.BUTTON_CROSS or ControllerState.BUTTON_DPAD_UP)
		val merged = InputMerge.merge(physical, touch)
		assertEquals(ControllerState.BUTTON_MOON or ControllerState.BUTTON_CROSS or ControllerState.BUTTON_DPAD_UP, merged.buttons)
	}

	@Test fun physicalIdleDoesNotCancelTouchAndViceVersa()
	{
		// the physical stick at rest (0) and a pressed touch button must both survive
		val physical = ControllerState(leftX = 0, leftY = 0)
		val touch = ControllerState(buttons = ControllerState.BUTTON_R1, rightY = -15000)
		val merged = InputMerge.merge(physical, touch)
		assertEquals(ControllerState.BUTTON_R1, merged.buttons)
		assertEquals(-15000, merged.rightY.toInt())
	}

	@Test fun analogTakesTheLargerMagnitude()
	{
		val physical = ControllerState(leftX = -30000, leftY = 500, l2State = 40U, r2State = 255U)
		val touch = ControllerState(leftX = 12000, leftY = -20000, l2State = 255U, r2State = 0U)
		val merged = InputMerge.merge(physical, touch)
		assertEquals(-30000, merged.leftX.toInt()) // physical is larger
		assertEquals(-20000, merged.leftY.toInt()) // touch is larger, sign kept
		assertEquals(255.toUByte(), merged.l2State)
		assertEquals(255.toUByte(), merged.r2State)
	}

	@Test fun motionComesFromThePhysicalSide()
	{
		val physical = ControllerState(gyroX = 1.5f, accelY = 0.9f)
		val touch = ControllerState()
		val merged = InputMerge.merge(physical, touch)
		assertEquals(1.5f, merged.gyroX, 0f)
		assertEquals(0.9f, merged.accelY, 0f)
	}

	@Test fun everyTouchSourceCounts()
	{
		// regression: only the last attached fragment used to be listened to, so the on-screen buttons were lost
		val sources = InputMerge.TouchSources()
		sources.set("on-screen", ControllerState(buttons = ControllerState.BUTTON_CROSS, leftX = 9000))
		sources.set("touchpad-only", ControllerState())
		assertEquals(ControllerState.BUTTON_CROSS, sources.merged().buttons)
		assertEquals(9000, sources.merged().leftX.toInt())
		// the second source updating must not erase the first one
		sources.set("touchpad-only", ControllerState(buttons = ControllerState.BUTTON_TOUCHPAD))
		assertEquals(ControllerState.BUTTON_CROSS or ControllerState.BUTTON_TOUCHPAD, sources.merged().buttons)
		sources.set("on-screen", ControllerState())
		assertEquals(ControllerState.BUTTON_TOUCHPAD, sources.merged().buttons)
		assertEquals(2, sources.sourceCount())
	}

	@Test fun newlyPressedNamesTheFirstPressOnly()
	{
		val idle = ControllerState()
		val cross = ControllerState(buttons = ControllerState.BUTTON_CROSS)
		assertEquals(listOf("Cross"), InputMerge.newlyPressed(idle, cross))
		assertTrue(InputMerge.newlyPressed(cross, cross).isEmpty())
		val both = ControllerState(buttons = ControllerState.BUTTON_CROSS or ControllerState.BUTTON_L1, l2State = 255U, leftX = 30000)
		assertEquals(listOf("L1", "L2", "left stick"), InputMerge.newlyPressed(cross, both))
		// small stick drift is not a press
		assertTrue(InputMerge.newlyPressed(idle, ControllerState(leftX = 2000)).isEmpty())
	}

	@Test fun pressTrackerGivesOnePressAndOneRelease()
	{
		val p = InputMerge.PressTracker()
		val down = ControllerState(buttons = ControllerState.BUTTON_DPAD_RIGHT)
		val ev = ArrayList<InputMerge.PressEvent>()
		ev += p.update(ControllerState(), 0)
		ev += p.update(down, 10)
		ev += p.update(down, 20) // same state sent again: nothing
		ev += p.update(down.copy(), 30)
		ev += p.update(ControllerState(), 250)
		ev += p.update(ControllerState(), 260)
		assertEquals(listOf(InputMerge.PressEvent("D-pad right", true, 0), InputMerge.PressEvent("D-pad right", false, 240)), ev)
	}

	@Test fun touchSourcesResetClearsEverySourceButKeepsThem()
	{
		val s = InputMerge.TouchSources()
		s.set("on-screen", ControllerState(buttons = ControllerState.BUTTON_DPAD_RIGHT, leftX = 30000))
		s.set("touchpad-only", ControllerState(buttons = ControllerState.BUTTON_TOUCHPAD))
		s.reset()
		assertEquals(0U, s.merged().buttons)
		assertEquals(0, s.merged().leftX.toInt())
		assertEquals(2, s.sourceCount())
	}
}
