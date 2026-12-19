// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

/** Keep an already-connected DualSense live across Home → resume. */
internal object ControllerResumePolicy {
	fun keepMonitor(
		resumed: Boolean,
		pipHid: Boolean,
		pipFocusRecovery: Boolean,
		callHold: Boolean,
		keepBackground: Boolean,
		finishing: Boolean
	): Boolean {
		if(finishing) return false
		return resumed || pipHid || pipFocusRecovery || callHold || keepBackground
	}

	fun retainConnectedState(
		previouslyConnected: Boolean,
		nowConnected: Boolean,
		msSinceResume: Long,
		graceMs: Long = 1500L
	): Boolean = previouslyConnected && !nowConnected && msSinceResume in 0 until graceMs
}
