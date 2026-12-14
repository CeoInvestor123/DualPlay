// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.input

import com.hdrdualcontroller.app.dualsense.DualSenseEdge
import com.hdrdualcontroller.app.lib.ControllerState
import com.hdrdualcontroller.app.session.InputMerge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerProfileTest
{
	private fun pad(vararg masks: UInt) = ControllerState(buttons = masks.fold(0U) { a, b -> a or b })

	@Test fun defaultProfileIsIdentityAndEdgeExtrasAreNothing()
	{
		val p = ControllerProfile()
		assertTrue(p.isDefault)
		for(source in MapSource.entries.filter { it.ps != null })
			assertEquals(source.ps, p.target(source))
		for(source in MapSource.entries.filter { it.isPolled })
			assertNull(p.target(source))
		val state = ControllerState(buttons = ControllerState.BUTTON_CROSS or ControllerState.BUTTON_DPAD_RIGHT, l2State = 200U, leftX = 12000)
		val out = p.remap(state)
		assertEquals(state.buttons, out.buttons)
		assertEquals(200.toUByte(), out.l2State)
		assertEquals(12000, out.leftX.toInt())
		assertFalse(p.needsPolling)
	}

	@Test fun remappedButtonPressesItsTargetAndReleasesWithItsSource()
	{
		val p = ControllerProfile().withTarget(MapSource.CROSS, PsButton.MOON).withTarget(MapSource.MOON, PsButton.CROSS)
		assertEquals(ControllerState.BUTTON_MOON, p.remap(pad(ControllerState.BUTTON_CROSS)).buttons)
		assertEquals(ControllerState.BUTTON_CROSS, p.remap(pad(ControllerState.BUTTON_MOON)).buttons)
		assertEquals(0U, p.remap(pad()).buttons) // released
	}

	@Test fun nothingTargetSwallowsTheButton()
	{
		val p = ControllerProfile().withTarget(MapSource.PS, null)
		assertEquals(0U, p.remap(pad(ControllerState.BUTTON_PS)).buttons)
		assertEquals(ControllerState.BUTTON_L1, p.remap(pad(ControllerState.BUTTON_PS, ControllerState.BUTTON_L1)).buttons)
	}

	@Test fun changingTheMappingMidGameNeverLatches()
	{
		// the button is held while the mapping changes: the new mapping applies at once and the release clears everything
		val held = pad(ControllerState.BUTTON_CROSS)
		val before = ControllerProfile().withTarget(MapSource.CROSS, PsButton.DPAD_RIGHT)
		assertEquals(ControllerState.BUTTON_DPAD_RIGHT, before.remap(held).buttons)
		val after = before.withTarget(MapSource.CROSS, PsButton.BOX)
		assertEquals(ControllerState.BUTTON_BOX, after.remap(held).buttons)
		assertEquals(0U, after.remap(pad()).buttons)
		assertEquals(0U, before.remap(pad()).buttons)
	}

	@Test fun triggersSwapAndDigitalToTriggerMappings()
	{
		val swap = ControllerProfile().withTarget(MapSource.L2, PsButton.R2).withTarget(MapSource.R2, PsButton.L2)
		val out = swap.remap(ControllerState(l2State = 90U))
		assertEquals(0.toUByte(), out.l2State)
		assertEquals(90.toUByte(), out.r2State)
		val toTrigger = ControllerProfile().withTarget(MapSource.L1, PsButton.L2)
		assertEquals(UByte.MAX_VALUE, toTrigger.remap(pad(ControllerState.BUTTON_L1)).l2State)
		assertEquals(0.toUByte(), toTrigger.remap(pad()).l2State)
		val triggerToButton = ControllerProfile().withTarget(MapSource.R2, PsButton.CROSS)
		assertEquals(ControllerState.BUTTON_CROSS, triggerToButton.remap(ControllerState(r2State = 200U)).buttons)
		assertEquals(0U, triggerToButton.remap(ControllerState(r2State = 5U)).buttons)
	}

	@Test fun polledButtonsMapOnlyWhileTheirBitIsSet()
	{
		val p = ControllerProfile().withTarget(MapSource.EDGE_LEFT_BACK, PsButton.CROSS).withTarget(MapSource.EDGE_RIGHT_FN, PsButton.R2)
			.withTarget(MapSource.MUTE, PsButton.DPAD_UP)
		assertTrue(p.needsPolling)
		assertTrue(p.needsEdgePolling)
		assertEquals(ControllerState.BUTTON_CROSS, p.remap(ControllerState(), DualSenseEdge.Button.LEFT_PADDLE.bit).buttons)
		assertEquals(UByte.MAX_VALUE, p.remap(ControllerState(), DualSenseEdge.Button.RIGHT_FN.bit).r2State)
		assertEquals(ControllerState.BUTTON_DPAD_UP, p.remap(ControllerState(), DualSenseEdge.MUTE_BIT).buttons)
		assertEquals(0U, p.remap(ControllerState(), DualSenseEdge.Button.RIGHT_PADDLE.bit).buttons) // unmapped extra
		assertEquals(0U, p.remap(ControllerState(), 0).buttons) // released
		assertFalse(ControllerProfile().withTarget(MapSource.MUTE, PsButton.PS).needsEdgePolling)
	}

	@Test fun touchControlsAreMergedAfterTheRemapSoTheyAreNeverRemapped()
	{
		val p = ControllerProfile().withTarget(MapSource.CROSS, PsButton.MOON)
		val sources = InputMerge.TouchSources().also { it.set("on-screen", pad(ControllerState.BUTTON_CROSS)) }
		val merged = InputMerge.merge(p.remap(ControllerState()), sources.merged())
		assertEquals(ControllerState.BUTTON_CROSS, merged.buttons) // the on-screen Cross stays Cross
		val both = InputMerge.merge(p.remap(pad(ControllerState.BUTTON_CROSS)), sources.merged())
		assertEquals(ControllerState.BUTTON_CROSS or ControllerState.BUTTON_MOON, both.buttons)
		sources.reset()
		assertEquals(0U, InputMerge.merge(p.remap(pad()), sources.merged()).buttons)
	}

	@Test fun swapAndFlipSticks()
	{
		val s = ControllerState(leftX = 1000, leftY = 2000, rightX = -3000, rightY = 4000)
		val swapped = ControllerProfile(swapSticks = true).remap(s)
		assertEquals(-3000, swapped.leftX.toInt()); assertEquals(4000, swapped.leftY.toInt())
		assertEquals(1000, swapped.rightX.toInt()); assertEquals(2000, swapped.rightY.toInt())
		val flipped = ControllerProfile(flipLeftY = true).remap(s)
		assertEquals(-2000, flipped.leftY.toInt()); assertEquals(1000, flipped.leftX.toInt()); assertEquals(4000, flipped.rightY.toInt())
		val both = ControllerProfile(swapSticks = true, flipLeftY = true).remap(s) // flip applies to the physical left stick, then swap
		assertEquals(-2000, both.rightY.toInt())
		assertEquals(Short.MAX_VALUE.toInt(), ControllerProfile(flipLeftY = true).remap(ControllerState(leftY = Short.MIN_VALUE)).leftY.toInt())
	}

	@Test fun deadZoneIsRadialAndRescaled()
	{
		val p = ControllerProfile(deadZoneLeft = 10, deadZoneRight = 0)
		val small = p.remap(ControllerState(leftX = 2000, leftY = 1000, rightX = 2000))
		assertEquals(0, small.leftX.toInt()); assertEquals(0, small.leftY.toInt())
		assertEquals(2000, small.rightX.toInt()) // 0% on the right stick
		val full = p.remap(ControllerState(leftX = Short.MAX_VALUE))
		assertEquals(Short.MAX_VALUE.toInt(), full.leftX.toInt())
		val mid = p.remap(ControllerState(leftX = 16384)).leftX.toInt()
		assertTrue(mid in 1..16383)
		assertEquals(0 to 0, ControllerProfile.deadZone(5, -5, 30))
	}

	@Test fun touchpadPressOnlyDropsTouchesButKeepsTheClick()
	{
		val s = ControllerState(buttons = ControllerState.BUTTON_TOUCHPAD)
		s.startTouch(100U, 100U)
		assertTrue(s.touches.any { it.id >= 0 })
		val out = ControllerProfile(touchpadPressOnly = true).remap(s)
		assertEquals(ControllerState.BUTTON_TOUCHPAD, out.buttons)
		assertTrue(out.touches.none { it.id >= 0 })
		assertTrue(ControllerProfile().remap(s).touches.any { it.id >= 0 })
	}

	@Test fun serializeParseRoundTripKeepsEverythingPerLayout()
	{
		val p = ControllerProfile(swapSticks = true, flipRightY = true, deadZoneLeft = 12, deadZoneRight = 30, touchpadPressOnly = true)
			.withTarget(MapSource.CROSS, PsButton.MOON).withTarget(MapSource.PS, null).withTarget(MapSource.EDGE_LEFT_FN, PsButton.R2)
		val back = ControllerProfile.parse(p.serialize())
		assertEquals(p.serialize(), back.serialize())
		assertEquals(PsButton.MOON, back.target(MapSource.CROSS))
		assertNull(back.target(MapSource.PS))
		assertEquals(PsButton.R2, back.target(MapSource.EDGE_LEFT_FN))
		assertTrue(back.swapSticks && back.flipRightY && !back.flipLeftY && back.touchpadPressOnly)
		assertEquals(12, back.deadZoneLeft); assertEquals(30, back.deadZoneRight)
		assertEquals("", ControllerProfile().serialize())
	}

	@Test fun settingTheDefaultTargetAgainRemovesTheEntry()
	{
		val p = ControllerProfile().withTarget(MapSource.CROSS, PsButton.MOON).withTarget(MapSource.CROSS, PsButton.CROSS)
		assertTrue(p.isDefault)
		assertEquals(0, p.remappedCount)
		assertTrue(ControllerProfile().withTarget(MapSource.MUTE, PsButton.PS).withTarget(MapSource.MUTE, null).isDefault)
	}

	@Test fun parseIgnoresGarbageAndClampsDeadZone()
	{
		val p = ControllerProfile.parse("NOPE=CROSS;CROSS=NOTHING;;@dzl=99;@dzr=x;L1=R1;@swap=1;MUTE")
		assertEquals(PsButton.R1, p.target(MapSource.L1))
		assertEquals(PsButton.CROSS, p.target(MapSource.CROSS))
		assertEquals(30, p.deadZoneLeft); assertEquals(0, p.deadZoneRight)
		assertTrue(p.swapSticks)
		assertTrue(ControllerProfile.parse(null).isDefault)
	}

	@Test fun layoutIsDetectedFromTheController()
	{
		assertEquals(ControllerLayout.PLAYSTATION, ControllerLayout.detect(0x054c, 0x0df2, "DualSense Edge Wireless Controller"))
		assertEquals(ControllerLayout.PLAYSTATION, ControllerLayout.detect(0, 0, "Wireless Controller"))
		assertEquals(ControllerLayout.XBOX, ControllerLayout.detect(0x045e, 0x0b12, "Xbox Wireless Controller"))
		assertEquals(ControllerLayout.SWITCH, ControllerLayout.detect(0x057e, 0x2009, "Pro Controller"))
		assertEquals(ControllerLayout.OTHER, ControllerLayout.detect(0x2dc8, 0x3106, "8BitDo Pro 2"))
		assertEquals(ControllerLayout.XBOX, ControllerLayout.parse("XBOX"))
		assertNull(ControllerLayout.parse(""))
	}
}
