// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FsrSessionPolicyTest {
    @Test fun displayTimingIsRateLimitedWithoutChangingFrameSampling() {
        assertTrue(FsrSessionPolicy.timingDue(0, 1))
        assertFalse(FsrSessionPolicy.timingDue(100, 250_000_099))
        assertTrue(FsrSessionPolicy.timingDue(100, 250_000_100))
    }
	@Test fun stickyDirectFallbackBlocksFsrAfterHomeResume() {
		assertTrue(FsrSessionPolicy.useFsr(true, false, false, 1920, 1080, 1920, 1080))
		assertFalse(FsrSessionPolicy.useFsr(true, true, false, 1920, 1080, 1920, 1080))
		assertFalse(FsrSessionPolicy.useFsr(false, false, false, 1920, 1080, 1920, 1080))
		assertFalse(FsrSessionPolicy.useFsr(true, false, true, 1920, 1080, 1920, 1080))
		assertFalse(FsrSessionPolicy.useFsr(true, false, false, 1920, 1080, 1280, 720))
		assertTrue(FsrSessionPolicy.useFsr(true, false, false, 1280, 720, 1920, 1080, 0))
		assertFalse(FsrSessionPolicy.useFsr(true, false, false, 1920, 1080, 1920, 1080, 0))
		assertTrue(FsrSessionPolicy.useFsr(true, false, false, 1920, 1080, 1920, 1080, 40))
	}
    @Test fun requestedOutputSizesRespectActiveDisplayAndHdr() {
        val qhd = UpscaleOutputMode.QHD
        val uhd = UpscaleOutputMode.UHD
        assertEquals(2560 to 1440, qhd.fixedSize(true, false, 1920, 1080, 3200, 1440))
        assertEquals(3840 to 2160, uhd.fixedSize(true, false, 1920, 1080, 3840, 2160))
        assertEquals(3840 to 2160, uhd.fixedSize(true, false, 1280, 720, 2160, 3840))
        assertNull(uhd.fixedSize(true, false, 1920, 1080, 2560, 1440))
        assertNull(qhd.fixedSize(true, false, 1920, 1080, 1920, 1080))
        assertNull(uhd.fixedSize(true, true, 1920, 1080, 3840, 2160))
        assertNull(uhd.fixedSize(false, false, 1920, 1080, 3840, 2160))
        assertNull(qhd.fixedSize(true, false, 3840, 2160, 3840, 2160))
        assertEquals(UpscaleOutputMode.DISPLAY, UpscaleOutputMode.fromValue("unknown"))
    }

}
