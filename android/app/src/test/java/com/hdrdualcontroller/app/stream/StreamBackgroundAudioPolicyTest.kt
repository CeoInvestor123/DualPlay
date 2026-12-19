package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamBackgroundAudioPolicyTest {
	@Test fun tvHomeMutesWhileTheSessionStaysAlive() {
		assertTrue(StreamBackgroundAudioPolicy.shouldMuteOutput(
			keepBackground = true, finishing = false, inPip = false, television = true, autoPaused = false))
	}

	@Test fun pipMobileAndFinishingKeepTheirOwnAudioPath() {
		assertFalse(StreamBackgroundAudioPolicy.shouldMuteOutput(true, false, true, true, false))
		assertFalse(StreamBackgroundAudioPolicy.shouldMuteOutput(true, false, false, false, false))
		assertFalse(StreamBackgroundAudioPolicy.shouldMuteOutput(true, true, false, true, false))
		assertFalse(StreamBackgroundAudioPolicy.shouldMuteOutput(false, false, false, true, false))
		assertFalse(StreamBackgroundAudioPolicy.shouldMuteOutput(true, false, false, true, true))
		assertTrue(StreamBackgroundAudioPolicy.shouldUnmuteOnResume(false))
		assertFalse(StreamBackgroundAudioPolicy.shouldUnmuteOnResume(true))
	}
}
