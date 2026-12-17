package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Test

class HidPollCadenceTest {
    @Test fun readTimeCountsTowardForegroundInterval() {
        assertEquals(12L, HidPollCadence.delayMs(0, true))
        assertEquals(6L, HidPollCadence.delayMs(6, true))
        assertEquals(5L, HidPollCadence.delayMs(20, true))
        assertEquals(94L, HidPollCadence.delayMs(6, false))
        assertEquals(18L, HidPollCadence.delayMs(0, true, false))
        assertEquals(10L, HidPollCadence.delayMs(20, true, false))
    }
}
