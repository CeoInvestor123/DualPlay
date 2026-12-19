package com.hdrdualcontroller.app.ui.psn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QrSignInLayoutTest {
	@Test fun televisionLandscapeKeepsTopSafeAreaAndFitsBothQrCodes() {
		assertTrue(QrSignInLayout.landscape(1280))
		assertEquals(36f, QrSignInLayout.topSafePadding(true, 720).value)
		assertEquals(48f, QrSignInLayout.topSafePadding(true, 1080).value)
		val size = QrSignInLayout.qrSize(1280, 720, landscape = true)
		assertTrue(size.value in 148f..260f)
		assertTrue(size.value * 2 + 96f <= 1280f)
	}
}
