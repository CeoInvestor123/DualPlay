package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Test

class ControllerTimingHealthTest
{
	@Test fun idleIsNotGradedPoor()
	{
		val window = ControllerTimingWindow()
		repeat(40) { window.record(it * 8_000_000L) }
		val snap = window.snapshot(40 * 8_000_000L)
		assertEquals("Idle", ControllerTimingHealth.label(true, snap, snap.lastSampleNs!! + 400_000_000L, snap.lastSampleNs))
	}

	@Test fun activeMotionCanBeConsistent()
	{
		val window = ControllerTimingWindow()
		repeat(40) { window.record(it * 8_000_000L) }
		val snap = window.snapshot(40 * 8_000_000L)
		assertEquals("Consistent", ControllerTimingHealth.label(true, snap, snap.lastSampleNs!! + 8_000_000L, snap.lastSampleNs))
	}
}
