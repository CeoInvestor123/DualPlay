package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GearButtonPositionTest
{
	@Test fun clampKeepsGearInsideSafeArea()
	{
		val clamped = GearButtonPosition.clamp(-40f, 900f, 1000f, 600f, 48f, 16f, 16f, 16f, 24f)
		assertEquals(16f, clamped.x)
		assertEquals(600f - 24f - 48f, clamped.y)
		val inside = GearButtonPosition.clamp(200f, 80f, 1000f, 600f, 48f, 16f, 16f, 16f, 24f)
		assertEquals(200f, inside.x)
		assertEquals(80f, inside.y)
	}

	@Test fun cornerPresetsAndResetArePersistentDefaults()
	{
		val topRight = GearButtonPosition.cornerPoint(GearButtonPosition.TOP_RIGHT, 1000f, 600f, 48f, 16f, 16f, 16f, 24f)
		assertEquals(1000f - 16f - 48f, topRight.x)
		assertEquals(16f, topRight.y)
		val reset = GearButtonPosition.reset()
		assertEquals(GearButtonPosition.TOP_LEFT, reset.corner)
		assertTrue(reset.x.isNaN())
		val resolved = GearButtonPosition.resolve(reset, 1000f, 600f, 48f, 16f, 16f, 16f, 24f)
		assertEquals(16f, resolved.x)
		assertEquals(16f, resolved.y)
		assertEquals("Bottom-Right", GearButtonPosition.label(GearButtonPosition.BOTTOM_RIGHT))
		assertEquals(GearButtonPosition.BOTTOM_LEFT, GearButtonPosition.snapCorner(10f, 500f, 1000f, 600f))
	}
}
