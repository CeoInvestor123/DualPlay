// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.input

import com.hdrdualcontroller.app.lib.ControllerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveInputTest
{
    @Test fun touchpadCoordinatesReflectOnlyActiveTouches() {
        val raw = ControllerState(touches = arrayOf(
            com.hdrdualcontroller.app.lib.ControllerTouch(x = 960U, y = 471U, id = 1),
            com.hdrdualcontroller.app.lib.ControllerTouch(x = 5U, y = 6U)))
        assertEquals(listOf(960 to 471), LiveMath.snapshot(raw, 0).touchPoints)
    }

	@Test fun digitalButtonsAndPolledBitsShowAsPressed()
	{
		val raw = ControllerState(buttons = ControllerState.BUTTON_CROSS)
		val none = LiveMath.snapshot(raw, 0)
		assertTrue(MapSource.entries.first { it.ps == PsButton.CROSS } in none.pressed)
		val edge = MapSource.entries.filter { it.isPolled }
		assertTrue(edge.isNotEmpty())
		for(source in edge)
		{
			assertFalse(source in none.pressed)
			assertTrue(source in LiveMath.snapshot(ControllerState(), source.polledBit).pressed)
		}
	}

	@Test fun releaseClearsEverything()
	{
		assertTrue(LiveMath.snapshot(ControllerState(), 0).pressed.isEmpty())
	}

	@Test fun triggersCountAsPressedFromThreshold()
	{
		val below = LiveMath.snapshot(ControllerState(l2State = (LiveMath.TRIGGER_PRESS - 1).toUByte()), 0)
		assertFalse(MapSource.L2 in below.pressed)
		val above = LiveMath.snapshot(ControllerState(l2State = 200U), 0)
		assertTrue(MapSource.L2 in above.pressed)
		assertEquals(200, above.l2)
		assertFalse(MapSource.R2 in above.pressed)
	}

	@Test fun stickMagnitudeIsClamped()
	{
		assertEquals(0f, LiveMath.magnitude(0, 0), 0.0001f)
		assertEquals(1f, LiveMath.magnitude(32767, 32767), 0.0001f)
		assertEquals(0.5f, LiveMath.magnitude(16384, 0), 0.01f)
	}

	@Test fun mappingPreviewShowsPhysicalButtonEvenIfRemapped() {
		val state = PhysicalInputState(ButtonMapping().assign(android.view.KeyEvent.KEYCODE_BUTTON_L1, PsButton.CROSS))
		assertTrue(state.key(android.view.KeyEvent.KEYCODE_BUTTON_L1, true))
		assertTrue(MapSource.L1 in state.snapshot().pressed)
		assertFalse(MapSource.CROSS in state.snapshot().pressed)
		state.key(android.view.KeyEvent.KEYCODE_BUTTON_L1, false)
		assertTrue(state.snapshot().pressed.isEmpty())
	}

	@Test fun physicalDpadKeyIsVisible() {
		val state = PhysicalInputState(ButtonMapping())
		assertTrue(state.key(android.view.KeyEvent.KEYCODE_DPAD_LEFT, true))
		assertTrue(MapSource.DPAD_LEFT in state.snapshot().pressed)
		state.key(android.view.KeyEvent.KEYCODE_DPAD_LEFT, false)
		assertFalse(MapSource.DPAD_LEFT in state.snapshot().pressed)
	}

	@Test fun physicalStateFollowsHatTriggerAndStickAndClears()
	{
		val state = PhysicalInputState(ButtonMapping())
		state.axes(1, 1f, 0f, 0.5f, 0f, 0f, 0f, 0.6f, 0f)
		var snap = state.snapshot()
		assertTrue(MapSource.DPAD_RIGHT in snap.pressed)
		assertTrue(MapSource.L2 in snap.pressed)
		assertTrue(snap.left > 0.45f && snap.left < 0.55f)
		state.polledBits = MapSource.entries.first { it.isPolled }.polledBit
		assertTrue(state.snapshot().pressed.any { it.isPolled })
		state.axes(1, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
		snap = state.snapshot()
		assertFalse(MapSource.DPAD_RIGHT in snap.pressed)
		assertEquals(0, snap.l2)
		state.clear()
		assertTrue(state.snapshot().pressed.isEmpty())
	}
}
