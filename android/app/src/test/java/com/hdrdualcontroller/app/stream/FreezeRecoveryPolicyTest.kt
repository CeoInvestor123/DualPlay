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
}
