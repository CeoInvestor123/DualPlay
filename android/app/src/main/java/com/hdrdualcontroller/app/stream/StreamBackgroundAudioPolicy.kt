// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/**
 * Home on Android TV keeps the session alive, but game audio must mute so the
 * launcher does not hear a stuttering background mix. Mobile PiP keeps audio.
 */
internal object StreamBackgroundAudioPolicy {
	fun shouldMuteOutput(
		keepBackground: Boolean,
		finishing: Boolean,
		inPip: Boolean,
		television: Boolean,
		autoPaused: Boolean
	): Boolean {
		if(finishing || inPip || autoPaused) return false
		return keepBackground && television
	}

	fun shouldUnmuteOnResume(autoPaused: Boolean): Boolean = !autoPaused
}
