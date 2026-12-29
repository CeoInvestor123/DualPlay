package com.hdrdualcontroller.app.psn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostDownRetryTest
{
	@Test fun backoffStaysBetweenThirtyAndSixtySeconds()
	{
		assertTrue(HostDownRetry.totalMs() in 30_000..60_000)
	}

	@Test fun onlyTheJoinTimeoutIsRetried()
	{
		assertTrue(HostDownRetry.isHostDown("5/6 ask the console to join", "Host is down"))
		assertFalse(HostDownRetry.isHostDown("3/6 create PSN session", "Host is down"))
		assertEquals("The console is still closing the last session or is asleep. Retrying...", HostDownRetry.MESSAGE)
	}
}
