package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DispatchLatencySamplesTest {
    @Test fun boundedRingEvictsAndExpiresWithoutChangingMeasurement() {
        val ring = DispatchLatencySamples(2)
        assertNull(ring.averageMs(0))
        ring.record(1_000_000_000L, 1_000_000L)
        ring.record(2_000_000_000L, 3_000_000L)
        assertEquals(2.0, ring.averageMs(2_000_000_000L)!!, 0.00001)
        ring.record(3_000_000_000L, 5_000_000L)
        assertEquals(4.0, ring.averageMs(3_000_000_000L)!!, 0.00001)
        assertEquals(5.0, ring.averageMs(7_000_000_000L)!!, 0.00001)
        assertNull(ring.averageMs(8_000_000_000L))
        ring.record(9_000_000_000L, 3_000_000L)
        ring.clear()
        assertNull(ring.averageMs(9_000_000_000L))
    }
}
