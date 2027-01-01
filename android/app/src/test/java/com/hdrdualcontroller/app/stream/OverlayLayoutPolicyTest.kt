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

	@Test fun compactTvGeometryKeepsUpperRightAndAllSelectedCorners() {
		assertEquals(OverlayLayoutPolicy.TOP_END, OverlayLayoutPolicy.DEFAULT_STATUS_CORNER)
		for(corner in 0..3) assertEquals(corner, OverlayLayoutPolicy.displayCorner(corner, true))
		for(width in listOf(720, 960, 1920)) {
			val small = OverlayLayoutPolicy.statusGeometry(0, true, width)
			val medium = OverlayLayoutPolicy.statusGeometry(1, true, width)
			val large = OverlayLayoutPolicy.statusGeometry(2, true, width)
			assertFalse(small.twoColumns)
			assertTrue(medium.twoColumns)
			assertTrue(large.twoColumns)
			assertTrue(medium.widthDp <= (width * 0.60f).toInt())
			assertTrue(large.widthDp <= (width * 0.66f).toInt())
			assertTrue(small.widthDp < medium.widthDp)
			assertTrue(medium.widthDp < large.widthDp)
			assertEquals(4, medium.outerPaddingDp)
			assertEquals(8, medium.columnGutterDp)
		}
	}

	@Test fun narrowPhoneOrXrViewportUsesOneColumnAndFitsWithinMargins() {
		for(width in listOf(280, 411, 680)) for(size in 0..2) {
			val layout = OverlayLayoutPolicy.statusGeometry(size, width == 680, width)
			assertFalse(layout.twoColumns)
			assertTrue(layout.widthDp + layout.outerPaddingDp * 2 <= width)
		}
	}

	@Test fun detailedColumnsPreserveEveryLineInOriginalOrder() {
		for(count in 0..40) {
			val metrics = List(count) { "metric $it" }
			val split = OverlayLayoutPolicy.detailedColumnSplit(count)
			assertEquals(metrics, metrics.take(split) + metrics.drop(split))
		}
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
