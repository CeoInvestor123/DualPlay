package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Test

class HidPollCadenceTest {
    @Test fun repeatedFailuresBackOffWithoutStarvingRecovery() {
        assertEquals(100L, HidPollCadence.failureDelayMs(1, true))
        assertEquals(200L, HidPollCadence.failureDelayMs(1, false))
        assertEquals(800L, HidPollCadence.failureDelayMs(4, true))
        assertEquals(1000L, HidPollCadence.failureDelayMs(20, false))
    }
    @Test fun readTimeCountsTowardForegroundInterval() {
        assertEquals(12L, HidPollCadence.delayMs(20, true, false, true))
        assertEquals(12L, HidPollCadence.delayMs(60, true, false, true))
        assertEquals(20L, HidPollCadence.delayMs(100, true, false, true))
        assertEquals(8L, HidPollCadence.delayMs(100, true, true, true))
        assertEquals(20L, HidPollCadence.delayMs(60, true, false, false))
        assertEquals(8L, HidPollCadence.delayMs(60, true, true, true))
        assertEquals(16L, HidPollCadence.delayMs(0, true, true, true))
        assertEquals(8L, HidPollCadence.delayMs(8, true, true, true))
        assertEquals(20L, HidPollCadence.delayMs(0, true))
        assertEquals(14L, HidPollCadence.delayMs(6, true))
        assertEquals(10L, HidPollCadence.delayMs(20, true))
        assertEquals(144L, HidPollCadence.delayMs(6, false))
        assertEquals(35L, HidPollCadence.delayMs(0, true, false))
        assertEquals(14L, HidPollCadence.delayMs(14, true, false, true))
        assertEquals(20L, HidPollCadence.delayMs(20, true, false))
        assertEquals(28L, HidPollCadence.delayMs(0, true, false, true))
        assertEquals(18L, HidPollCadence.delayMs(10, true, false, true))
    }
}
