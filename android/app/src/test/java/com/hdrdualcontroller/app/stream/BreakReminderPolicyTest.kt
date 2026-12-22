package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class BreakReminderPolicyTest {
	@Test fun defaultIntervalIsSixtyMinutes() {
		assertEquals(60, BreakReminderPolicy.intervalMinutes(0))
		assertEquals(60, BreakReminderPolicy.DEFAULT_INTERVAL_MINUTES)
		assertEquals(10, BreakReminderPolicy.SUGGESTED_BREAK_MINUTES)
	}

	@Test fun reminderFiresOnlyWhenEnabledAndDue() {
		assertFalse(BreakReminderPolicy.shouldRemind(false, 60, 60))
		assertFalse(BreakReminderPolicy.shouldRemind(true, 59, 60))
		assertTrue(BreakReminderPolicy.shouldRemind(true, 60, 60))
		assertTrue(BreakReminderPolicy.message().contains("10-minute"))
		assertTrue(BreakReminderPolicy.message().contains("keeps running"))
	}
}
