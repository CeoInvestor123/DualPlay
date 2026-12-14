// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.touchcontrols

import com.hdrdualcontroller.app.lib.ControllerState
import com.hdrdualcontroller.app.session.InputMerge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v26: one tap on a touch control is exactly one press and one release, and every way a touch can end clears it. */
class TouchReleaseTest
{
	private fun tracker(): Pair<PointerTracker, MutableList<Vector?>>
	{
		val log = mutableListOf<Vector?>()
		return PointerTracker().also { it.positionChangedCallback = { p -> log += p } } to log
	}

	@Test fun tapIsOnePressAndOneRelease()
	{
		val (t, log) = tracker()
		t.down(0, 10f, 10f, first = true)
		t.move(0, 12f, 11f)
		t.up(0, last = true)
		assertEquals(1, log.count { it != null && it.x == 10f })
		assertNull(log.last())
		assertEquals(1, log.count { it == null })
		assertFalse(t.isTracking)
	}

	@Test fun cancelReleases()
	{
		val (t, log) = tracker()
		t.down(3, 1f, 1f, first = true)
		t.cancel()
		assertNull(t.position)
		assertEquals(1, log.count { it == null })
		t.cancel() // already idle: no second event
		assertEquals(1, log.count { it == null })
	}

	@Test fun freshDownReleasesAStaleTouchFirst()
	{
		val (t, log) = tracker()
		t.down(0, 1f, 1f, first = true) // its UP/CANCEL never arrived
		t.down(0, 5f, 5f, first = true) // before v26 this second DOWN was ignored and the first press stayed
		assertEquals(listOf(Vector(1f, 1f), null, Vector(5f, 5f)), log)
		t.up(0, last = true)
		assertNull(t.position)
	}

	@Test fun otherFingerLeavingDoesNotRelease()
	{
		val (t, _) = tracker()
		t.down(0, 1f, 1f, first = true)
		t.down(1, 9f, 9f, first = false) // second finger on the same control is ignored
		t.up(1, last = false)
		assertEquals(Vector(1f, 1f), t.position)
		t.up(0, last = false) // POINTER_UP of the tracked finger
		assertNull(t.position)
	}

	@Test fun lastUpReleasesWhateverTheId()
	{
		val (t, _) = tracker()
		t.down(2, 1f, 1f, first = false)
		t.up(0, last = true)
		assertNull(t.position)
	}

	@Test fun moveOfAnotherPointerIsIgnored()
	{
		val (t, log) = tracker()
		t.down(0, 1f, 1f, first = true)
		t.move(4, 50f, 50f)
		assertEquals(1, log.size)
	}

	// ---- the whole on-screen D-pad chain: finger -> direction -> buttons -> merged touch state -> press/release events ----

	private class Chain
	{
		val sources = InputMerge.TouchSources()
		val presses = InputMerge.PressTracker()
		val events = mutableListOf<InputMerge.PressEvent>()
		var direction: DPadDirection? = null
		var clock = 0L
		val tracker = PointerTracker().also { t ->
			t.positionChangedCallback = { p ->
				direction = DPadMath.nextState(p, 100f, 100f, direction)
				send()
			}
		}

		fun send()
		{
			sources.set("on-screen", ControllerState(buttons = DPadMath.buttons(direction)))
			events += presses.update(sources.merged(), clock)
		}

		val merged get() = sources.merged()
	}

	@Test fun dpadRightTapIsExactlyOnePress()
	{
		val c = Chain()
		c.tracker.down(0, 90f, 50f, first = true)
		c.clock = 80
		c.tracker.move(0, 92f, 52f) // wobble inside the right sector
		c.tracker.move(0, 91f, 49f)
		c.send() // the state is re-sent unchanged (sensor updates do this constantly)
		c.send()
		c.clock = 120
		c.tracker.up(0, last = true)
		val rights = c.events.filter { it.name == "D-pad right" }
		assertEquals(1, rights.count { it.pressed })
		assertEquals(1, rights.count { !it.pressed })
		assertEquals(120L, rights.single { !it.pressed }.heldMs)
		assertEquals(0U, c.merged.buttons)
	}

	@Test fun dpadCancelledGestureEndsCleared()
	{
		val c = Chain()
		c.tracker.down(0, 90f, 50f, first = true)
		assertEquals(ControllerState.BUTTON_DPAD_RIGHT, c.merged.buttons)
		c.tracker.cancel() // ACTION_CANCEL, detach, pause or focus loss
		assertEquals(0U, c.merged.buttons)
		assertEquals(listOf(true, false), c.events.map { it.pressed })
	}

	@Test fun resetOnPauseClearsAHeldDirection()
	{
		val c = Chain()
		c.tracker.down(0, 90f, 50f, first = true)
		c.sources.reset()
		assertEquals(0U, c.merged.buttons)
	}

	@Test fun touchReleaseDoesNotLeaveAPhysicalDpadLatched()
	{
		val physical = ControllerState()
		val c = Chain()
		c.tracker.down(0, 90f, 50f, first = true)
		c.tracker.up(0, last = true)
		assertEquals(0U, InputMerge.merge(physical, c.merged).buttons)
		// physical hat right then centred again
		physical.buttons = ControllerState.BUTTON_DPAD_RIGHT
		assertEquals(ControllerState.BUTTON_DPAD_RIGHT, InputMerge.merge(physical, c.merged).buttons)
		physical.buttons = 0U
		assertEquals(0U, InputMerge.merge(physical, c.merged).buttons)
	}

	@Test fun hatMapsToDpadBitsAndCentreIsEmpty()
	{
		assertEquals(ControllerState.BUTTON_DPAD_RIGHT, DPadMath.hatButtons(1f, 0f))
		assertEquals(ControllerState.BUTTON_DPAD_LEFT or ControllerState.BUTTON_DPAD_UP, DPadMath.hatButtons(-1f, -1f))
		assertEquals(0U, DPadMath.hatButtons(0f, 0f))
		assertEquals(0U, DPadMath.hatButtons(0.4f, -0.4f))
	}

	@Test fun directionsAndButtonsAreConsistent()
	{
		assertEquals(DPadDirection.RIGHT, DPadMath.directionForPosition(Vector(90f, 50f), 100f, 100f))
		assertEquals(DPadDirection.LEFT, DPadMath.directionForPosition(Vector(10f, 50f), 100f, 100f))
		assertEquals(DPadDirection.UP, DPadMath.directionForPosition(Vector(50f, 10f), 100f, 100f))
		assertEquals(DPadDirection.DOWN, DPadMath.directionForPosition(Vector(50f, 90f), 100f, 100f))
		assertNull(DPadMath.nextState(null, 100f, 100f, DPadDirection.RIGHT))
		// the centre dead zone keeps the previous direction
		assertEquals(DPadDirection.RIGHT, DPadMath.nextState(Vector(52f, 50f), 100f, 100f, DPadDirection.RIGHT))
		assertTrue(DPadMath.buttons(DPadDirection.RIGHT_DOWN) and ControllerState.BUTTON_DPAD_RIGHT != 0U)
	}
}
