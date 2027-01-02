package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class LatencyProfileTest {
    @Test fun stableIdsPreserveExistingPacingPreferences() {
        assertEquals(LatencyProfile.BALANCED, LatencyProfile.fromId(0))
        assertEquals(LatencyProfile.LOW, LatencyProfile.fromId(1))
        assertEquals(LatencyProfile.ULTRA_LOW, LatencyProfile.fromId(2))
        assertEquals(LatencyProfile.STABLE, LatencyProfile.fromId(3))
        assertEquals(LatencyProfile.BALANCED, LatencyProfile.fromId(-1))
        assertEquals(LatencyProfile.BALANCED, LatencyProfile.fromId(9))
        assertEquals(4, LatencyProfile.entries.map { it.id }.toSet().size)
    }
}
