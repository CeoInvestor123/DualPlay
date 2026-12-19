package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamToolReorderTest {
	@Test fun dpadMovesAChipWithoutDroppingIds() {
		val start = StreamToolOrder.current
		val moved = StreamToolReorder.move(start, "mini", -1)
		assertEquals("mini", moved.first())
		assertEquals(start.toSet(), moved.toSet())
		assertEquals(start, StreamToolReorder.move(start, "status", -1))
		assertEquals(start, StreamToolReorder.move(start, "missing", 1))
	}
}
