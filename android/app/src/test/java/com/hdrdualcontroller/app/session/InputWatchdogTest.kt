package com.hdrdualcontroller.app.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputWatchdogTest
{
	@Test fun quietPadDoesNothing()
	{
		val w = InputWatchdog(); w.reset(0)
		assertEquals(InputWatchdog.Change.NONE, w.tick(10_000))
		assertFalse(w.feeding)
	}

	@Test fun hidChangesWithoutEventsStartFeeding()
	{
		val w = InputWatchdog(); w.reset(0)
		for(t in listOf(5000L, 5050L, 5100L)) w.onHidChanged(t)
		assertEquals(InputWatchdog.Change.NONE, w.tick(5100)) // not confirmed yet
		assertEquals(InputWatchdog.Change.STARTED, w.tick(5400))
		assertTrue(w.feeding)
		assertEquals(InputWatchdog.Change.NONE, w.tick(5900)) // only once
	}

	@Test fun eventsArrivingMeanNoWarning()
	{
		val w = InputWatchdog(); w.reset(0)
		w.onHidChanged(5000); w.onHidChanged(5010)
		assertEquals(InputWatchdog.Change.NONE, w.onRealEvent(5012))
		w.onHidChanged(5020)
		assertEquals(InputWatchdog.Change.NONE, w.tick(5600))
		assertFalse(w.feeding)
	}

	@Test fun recentEventsKeepItQuiet()
	{
		val w = InputWatchdog(); w.reset(0)
		w.onRealEvent(4000)
		for(t in listOf(5000L, 5100L, 5200L, 5300L)) w.onHidChanged(t) // only 1.3 s since the last event
		assertEquals(InputWatchdog.Change.NONE, w.tick(5700))
	}

	@Test fun eventsComingBackStopFeeding()
	{
		val w = InputWatchdog(); w.reset(0)
		for(t in listOf(5000L, 5050L, 5100L)) w.onHidChanged(t)
		w.tick(5500)
		assertTrue(w.feeding)
		assertEquals(InputWatchdog.Change.NONE, w.onRealEvent(6000))
		assertTrue(w.feeding)
		assertEquals(InputWatchdog.Change.NONE, w.onHidSnapshot(6010, false))
		assertEquals(InputWatchdog.Change.NONE, w.onHidSnapshot(6110, false))
		assertEquals(InputWatchdog.Change.STOPPED, w.onHidSnapshot(6210, false))
		assertFalse(w.feeding)
		assertEquals(0L, w.quietFor(6000))
	}

	@Test fun expiredHidReturnsAuthorityToAndroid() {
		val w = InputWatchdog(); w.reset(0)
		for(t in 600L..1100L step 100L) w.onHidSnapshot(t, true)
		assertEquals(InputWatchdog.Change.STARTED, w.tick(1100))
		assertTrue(w.expireHid())
		assertFalse(w.feeding)
		assertEquals(InputWatchdog.Change.NONE, w.tick(2000))
	}

	@Test fun centredHelper()
	{
		assertTrue(InputWatchdog.centred(0, 100, -2499))
		assertFalse(InputWatchdog.centred(0, 4497, 0))
		assertFalse(InputWatchdog.centred(-32767))
	}

	@Test fun idlePadChangesDoNotStartFeeding()
	{
		val w = InputWatchdog(); w.reset(0)
		for(t in listOf(5000L, 5050L, 5100L, 5200L)) w.onHidChanged(t, false)
		assertEquals(InputWatchdog.Change.NONE, w.tick(6000))
		assertFalse(w.feeding)
		for(t in listOf(7000L, 7050L, 7100L)) w.onHidChanged(t, true)
		assertEquals(InputWatchdog.Change.STARTED, w.tick(7500))
	}

	@Test fun heldControlOrMissedReleaseUsesFreshMismatch() {
		val w = InputWatchdog(); w.reset(0)
		for(t in 600L..1100L step 100L) w.onHidSnapshot(t, true)
		assertEquals(InputWatchdog.Change.STARTED, w.tick(1100))
		assertEquals(InputWatchdog.Change.NONE, w.onRealEvent(1200))
		assertEquals(InputWatchdog.Change.NONE, w.onHidSnapshot(1210, true))
		assertTrue(w.feeding)
	}

	@Test fun staleReportAndIdleNeverTriggerMismatchRecovery() {
		val w = InputWatchdog(); w.reset(0)
		w.onHidSnapshot(700, true)
		assertEquals(InputWatchdog.Change.NONE, w.tick(1500))
		for(t in 1600L..2000L step 100L) w.onHidSnapshot(t, true)
		w.invalidateHid()
		assertEquals(InputWatchdog.Change.NONE, w.tick(2000))
		for(t in 2100L..2500L step 100L) w.onHidSnapshot(t, false)
		assertEquals(InputWatchdog.Change.NONE, w.tick(2500))
	}
}
