package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Test

class HidPollCadenceTest {
    @Test fun readTimeCountsTowardForegroundInterval() {
        assertEquals(20L, HidPollCadence.delayMs(0, true))
        assertEquals(14L, HidPollCadence.delayMs(6, true))
        assertEquals(10L, HidPollCadence.delayMs(20, true))
        assertEquals(144L, HidPollCadence.delayMs(6, false))
        assertEquals(35L, HidPollCadence.delayMs(0, true, false))
        assertEquals(20L, HidPollCadence.delayMs(20, true, false))
    }
}
