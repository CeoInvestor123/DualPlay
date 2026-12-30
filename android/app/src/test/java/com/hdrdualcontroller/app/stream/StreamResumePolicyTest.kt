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

	@Test fun emptyResumeLaunchKeepsTheLiveSessionFlag() {
		assertFalse(StreamResumePolicy.releaseRetainedSessionOnEmptyLaunch(true))
		assertTrue(StreamResumePolicy.releaseRetainedSessionOnEmptyLaunch(false))
	}

	@Test fun leavingTheStreamMarksThePictureStaleUnlessPipKeepsTheSurface() {
		assertTrue(StreamResumePolicy.markPictureStaleOnStop(finishing = false, inPip = false))
		assertFalse(StreamResumePolicy.markPictureStaleOnStop(finishing = false, inPip = true))
		assertFalse(StreamResumePolicy.markPictureStaleOnStop(finishing = true, inPip = false))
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
		assertEquals(StreamResumePolicy.Picture.REATTACH, StreamResumePolicy.picture(
			sessionLive = true, surfaceValid = true, width = 1920, height = 1080,
			surfaceLost = false, decoderAttached = false, armed = false, sameSurface = true))
	}

	@Test fun keyframeRetriesStopOnlyAfterNewSurfaceRelease() {
		assertTrue(StreamResumePolicy.shouldRetryKeyframe(20, 20))
		assertTrue(StreamResumePolicy.shouldRetryKeyframe(20, 0))
		assertTrue(StreamResumePolicy.shouldRetryKeyframe(null, 20))
		assertTrue(StreamResumePolicy.shouldRetryKeyframe(20, null))
		assertFalse(StreamResumePolicy.shouldRetryKeyframe(20, 21))
	}

	@Test fun healthySurfaceOnlyAsksForAKeyframe() {
		assertEquals(StreamResumePolicy.Picture.KEYFRAME, StreamResumePolicy.picture(
			sessionLive = true, surfaceValid = true, width = 1280, height = 720,
			surfaceLost = false, decoderAttached = true, armed = false, sameSurface = true))
		assertEquals(StreamResumePolicy.Picture.WAIT, StreamResumePolicy.picture(
			sessionLive = false, surfaceValid = true, width = 1280, height = 720,
			surfaceLost = true, decoderAttached = false, armed = true, sameSurface = false))
	}

	@Test fun visibleStreamRetriesUntilTheDecoderIsBackOnTheSurface() {
		assertTrue(StreamResumePolicy.shouldRetryPicture(
			sessionLive = true, resumed = true, finishing = false, inPip = false,
			surfaceValid = true, decoderAttached = false, surfaceLost = true))
		assertTrue(StreamResumePolicy.shouldRetryPicture(
			sessionLive = true, resumed = true, finishing = false, inPip = false,
			surfaceValid = false, decoderAttached = false, surfaceLost = true))
		assertFalse(StreamResumePolicy.shouldRetryPicture(
			sessionLive = true, resumed = true, finishing = false, inPip = false,
			surfaceValid = true, decoderAttached = true, surfaceLost = false))
		assertFalse(StreamResumePolicy.shouldRetryPicture(
			sessionLive = true, resumed = true, finishing = false, inPip = true,
			surfaceValid = true, decoderAttached = false, surfaceLost = true))
	}
}
