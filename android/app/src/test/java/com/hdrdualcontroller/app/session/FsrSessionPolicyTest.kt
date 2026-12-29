// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FsrSessionPolicyTest {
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
}
