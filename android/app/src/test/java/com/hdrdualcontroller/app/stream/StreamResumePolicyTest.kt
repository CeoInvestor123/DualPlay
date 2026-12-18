// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamResumePolicyTest {
	@Test fun launcherReturnsOnlyWhileASessionIsRetained() {
		assertFalse(StreamResumePolicy.shouldReturnToStream(false))
		assertTrue(StreamResumePolicy.shouldReturnToStream(true))
	}

	@Test fun lostOrArmedSurfaceRebuildsTheDecoderWithoutANewSession() {
		assertEquals(StreamResumePolicy.Picture.WAIT, StreamResumePolicy.picture(
			sessionLive = true, surfaceValid = false, width = 1920, height = 1080,
			surfaceLost = true, decoderAttached = false, armed = true, sameSurface = false))
		assertEquals(StreamResumePolicy.Picture.REATTACH, StreamResumePolicy.picture(
			sessionLive = true, surfaceValid = true, width = 1920, height = 1080,
			surfaceLost = true, decoderAttached = false, armed = true, sameSurface = false))
		assertEquals(StreamResumePolicy.Picture.REATTACH, StreamResumePolicy.picture(
			sessionLive = true, surfaceValid = true, width = 1920, height = 1080,
			surfaceLost = false, decoderAttached = true, armed = true, sameSurface = true))
	}

	@Test fun healthySurfaceOnlyAsksForAKeyframe() {
		assertEquals(StreamResumePolicy.Picture.KEYFRAME, StreamResumePolicy.picture(
			sessionLive = true, surfaceValid = true, width = 1280, height = 720,
			surfaceLost = false, decoderAttached = true, armed = false, sameSurface = true))
		assertEquals(StreamResumePolicy.Picture.WAIT, StreamResumePolicy.picture(
			sessionLive = false, surfaceValid = true, width = 1280, height = 720,
			surfaceLost = true, decoderAttached = false, armed = true, sameSurface = false))
	}
}
