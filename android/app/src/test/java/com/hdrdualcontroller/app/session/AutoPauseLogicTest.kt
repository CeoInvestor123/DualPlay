package com.hdrdualcontroller.app.session

import com.hdrdualcontroller.app.session.AutoPauseLogic.Event
import com.hdrdualcontroller.app.session.AutoPauseLogic.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPauseLogicTest
{
	@Test fun callPausesAndButtonAfterCallResumes()
	{
		val a = AutoPauseLogic()
		assertEquals(Event.NONE, a.update(0, false, true, true))
		assertEquals(Event.PAUSED, a.update(500, true, true, true))
		assertEquals(Reason.CALL, a.reason)
		assertFalse(a.onButton()) // call still active: a button does nothing
		assertEquals(Event.NONE, a.update(1000, true, true, true))
		assertEquals(Event.CLEARED, a.update(1500, false, true, true))
		assertTrue(a.waiting)
		assertTrue(a.onButton())
		assertFalse(a.paused)
	}

	@Test fun controllerGoneNeedsDebounce()
	{
		val a = AutoPauseLogic()
		assertEquals(Event.NONE, a.update(0, false, false, true))
		assertEquals(Event.NONE, a.update(900, false, false, true))
		assertEquals(Event.NONE, a.update(1000, false, true, true)) // came back within the blip
		assertEquals(Event.NONE, a.update(1100, false, false, true))
		assertEquals(Event.PAUSED, a.update(2100, false, false, true))
		assertEquals(Reason.CONTROLLER, a.reason)
	}

	@Test fun reconnectThenButtonResumes()
	{
		val a = AutoPauseLogic()
		a.update(0, false, false, true)
		a.update(1000, false, false, true)
		assertTrue(a.paused)
		assertFalse(a.onButton())
		assertEquals(Event.CLEARED, a.update(3000, false, true, true))
		assertTrue(a.onButton())
		assertFalse(a.paused)
	}

	@Test fun causeComingBackWhileWaitingKeepsPaused()
	{
		val a = AutoPauseLogic()
		a.update(0, true, true, true)
		a.update(500, false, true, true)
		assertTrue(a.waiting)
		assertEquals(Event.REASON_CHANGED, a.update(1000, true, true, true))
		assertFalse(a.waiting)
		assertFalse(a.onButton())
	}

	@Test fun callWinsOverController()
	{
		val a = AutoPauseLogic()
		a.update(0, false, false, true)
		assertEquals(Event.PAUSED, a.update(1000, true, false, true))
		assertEquals(Reason.CALL, a.reason)
		assertEquals(Event.REASON_CHANGED, a.update(1500, false, false, true))
		assertEquals(Reason.CONTROLLER, a.reason)
	}

	@Test fun disabledNeverPausesAndResumesOnDisable()
	{
		val a = AutoPauseLogic()
		assertEquals(Event.NONE, a.update(0, true, true, false))
		assertFalse(a.paused)
		assertEquals(Event.PAUSED, a.update(10, true, true, true))
		assertEquals(Event.RESUMED, a.update(20, true, true, false))
		assertFalse(a.paused)
	}

	@Test fun forceResumeIgnoresCauseUntilItClears()
	{
		val a = AutoPauseLogic()
		a.update(0, true, true, true)
		assertTrue(a.forceResume())
		assertEquals(Event.NONE, a.update(500, true, true, true)) // same call: ignored
		assertFalse(a.paused)
		a.update(1000, false, true, true)
		assertEquals(Event.PAUSED, a.update(2000, true, true, true)) // a new call pauses again
	}
}
