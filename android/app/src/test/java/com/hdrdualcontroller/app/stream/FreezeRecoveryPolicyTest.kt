// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreezeRecoveryPolicyTest
{
	@Test fun beta43CsvSpikeIsIdrWaitFreeze()
	{
		assertTrue(
			FreezeRecoveryPolicy.matchesBeta43CsvSpike(
				releaseGapMs = 1111.49,
				recoverySkipsBefore = 153,
				recoverySkipsAfter = 193,
				packetLossPct = 0.0,
				decodeP95Ms = 10.380
			)
		)
	}

	@Test fun ordinaryCadenceIsNotAFreeze()
	{
		assertFalse(
			FreezeRecoveryPolicy.isIdrWaitFreeze(
				releaseGapMs = 40.98,
				recoverySkipJump = 0,
				packetLossPct = 0.0,
				decodeP95Ms = 10.4
			)
		)
	}

    @Test fun singleFrameThenStallRequestsIdrAndRebuildsOnlyWithIngress() {
        val watch = PictureProgressWatchdog()
        val A = PictureProgressWatchdog.Action.NONE
        val K = PictureProgressWatchdog.Action.KEYFRAME
        val R = PictureProgressWatchdog.Action.REBUILD
        fun check(expected: PictureProgressWatchdog.Action, t: Long, release: Long, bytes: Long) =
            org.junit.Assert.assertEquals(expected, watch.sample(t, release, bytes, true))
        check(A, 0, 1, 100)
        check(K, 2000, 1, 200)
        check(K, 4000, 1, 300)
        check(R, 6000, 1, 400)
        check(A, 7000, 2, 500)
        check(A, 8000, 60, 600)
    }

    @Test fun silentSourceNeverRebuildsAndDetachedSurfaceResets() {
        val watch = PictureProgressWatchdog()
        for(t in 0L..30000L step 1000L) {
            assertTrue(watch.sample(t, 1, 100, true) != PictureProgressWatchdog.Action.REBUILD)
        }
        org.junit.Assert.assertEquals(PictureProgressWatchdog.Action.NONE, watch.sample(31000, 1, 100, false))
        org.junit.Assert.assertEquals(PictureProgressWatchdog.Action.NONE, watch.sample(32000, 1, 200, true))
    }
    @Test fun silentIngressDoesNotTriggerKeyframeStorm() {
        val watch = PictureProgressWatchdog()
        for(t in 0L..12000L step 1000L)
            org.junit.Assert.assertEquals(PictureProgressWatchdog.Action.NONE, watch.sample(t, 1, 100, true))
        org.junit.Assert.assertEquals(PictureProgressWatchdog.Action.KEYFRAME, watch.sample(13000, 1, 400, true))
    }
}
