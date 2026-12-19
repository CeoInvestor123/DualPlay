package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class OverlayLayoutPolicyTest {
	@Test fun closedPanelKeepsPreferredCorner() {
		assertEquals(0, OverlayLayoutPolicy.displayCorner(0, false))
		assertEquals(3, OverlayLayoutPolicy.displayCorner(3, false))
	}

	@Test fun openStreamOptionsMovesOverlayClearOfThePane() {
		assertEquals(OverlayLayoutPolicy.TOP_END, OverlayLayoutPolicy.displayCorner(0, true))
		assertEquals(OverlayLayoutPolicy.TOP_END, OverlayLayoutPolicy.displayCorner(3, true))
		assertEquals(OverlayLayoutPolicy.TOP_END, OverlayLayoutPolicy.displayCorner(1, true))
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
