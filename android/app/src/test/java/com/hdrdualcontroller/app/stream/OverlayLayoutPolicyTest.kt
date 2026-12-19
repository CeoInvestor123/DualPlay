package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayLayoutPolicyTest {
	@Test fun closedPanelKeepsPreferredCorner() {
		assertEquals(0, OverlayLayoutPolicy.displayCorner(0, false))
		assertEquals(3, OverlayLayoutPolicy.displayCorner(3, false))
	}

	@Test fun openStreamOptionsHonorsTheUsersCornerInsteadOfJumping() {
		assertEquals(OverlayLayoutPolicy.TOP_START, OverlayLayoutPolicy.displayCorner(0, true))
		assertEquals(OverlayLayoutPolicy.BOTTOM_START, OverlayLayoutPolicy.displayCorner(3, true))
		assertEquals(OverlayLayoutPolicy.TOP_END, OverlayLayoutPolicy.displayCorner(1, true))
		assertEquals(OverlayLayoutPolicy.BOTTOM_END, OverlayLayoutPolicy.displayCorner(2, true))
	}

	@Test fun miniBarUsesTopOrBottomBands() {
		assertTrue(OverlayLayoutPolicy.miniAtTop(0))
		assertTrue(OverlayLayoutPolicy.miniAtTop(1))
		assertFalse(OverlayLayoutPolicy.miniAtTop(2))
		assertFalse(OverlayLayoutPolicy.miniAtTop(3))
		assertEquals("Top", OverlayLayoutPolicy.miniBandLabel(1))
		assertEquals("Bottom", OverlayLayoutPolicy.miniBandLabel(2))
		assertEquals(OverlayLayoutPolicy.BOTTOM_START, OverlayLayoutPolicy.nextMiniBand(0))
		assertEquals(OverlayLayoutPolicy.TOP_START, OverlayLayoutPolicy.nextMiniBand(3))
	}

	@Test fun sizeAndCornerLabelsAreExplicitForTvControls() {
		assertEquals("Small", OverlayLayoutPolicy.sizeLabel(0))
		assertEquals("Large", OverlayLayoutPolicy.sizeLabel(2))
		assertEquals("Top left", OverlayLayoutPolicy.cornerLabel(0))
		assertEquals("Bottom right", OverlayLayoutPolicy.cornerLabel(2))
		assertEquals(1, OverlayLayoutPolicy.nextSize(0))
		assertEquals(0, OverlayLayoutPolicy.nextCorner(3))
	}
}
