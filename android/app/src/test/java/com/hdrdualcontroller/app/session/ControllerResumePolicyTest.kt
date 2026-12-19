package com.hdrdualcontroller.app.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ControllerResumePolicyTest {
	@Test fun tvHomeKeepsTheHidMonitorWhileTheSessionIsRetained() {
		assertTrue(ControllerResumePolicy.keepMonitor(
			resumed = false, pipHid = false, pipFocusRecovery = false, callHold = false,
			keepBackground = true, finishing = false))
		assertFalse(ControllerResumePolicy.keepMonitor(
			resumed = false, pipHid = false, pipFocusRecovery = false, callHold = false,
			keepBackground = false, finishing = false))
		assertFalse(ControllerResumePolicy.keepMonitor(
			resumed = true, pipHid = false, pipFocusRecovery = false, callHold = false,
			keepBackground = true, finishing = true))
	}

	@Test fun briefDisconnectAfterResumeDoesNotDropALivePad() {
		assertTrue(ControllerResumePolicy.retainConnectedState(true, false, 200))
		assertFalse(ControllerResumePolicy.retainConnectedState(true, false, 2000))
		assertFalse(ControllerResumePolicy.retainConnectedState(false, false, 200))
		assertFalse(ControllerResumePolicy.retainConnectedState(true, true, 200))
	}
}
