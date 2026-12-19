package com.hdrdualcontroller.app.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverArtCacheTest {
	@Test fun downsampleKeepsTvCoverArtNearTheTileSize() {
		assertEquals(1, CoverArtCache.sampleSize(320, 320))
		assertEquals(2, CoverArtCache.sampleSize(1024, 1024))
		assertTrue(CoverArtCache.sampleSize(2048, 2048) >= 4)
		assertEquals(384, CoverArtCache.maxPx())
	}
}
