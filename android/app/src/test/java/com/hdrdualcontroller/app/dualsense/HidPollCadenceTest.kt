package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Test

class HidPollCadenceTest {
    @Test fun readTimeCountsTowardForegroundInterval() {
        assertEquals(15L, HidPollCadence.delayMs(0, true))
        assertEquals(9L, HidPollCadence.delayMs(6, true))
        assertEquals(4L, HidPollCadence.delayMs(20, true))
        assertEquals(94L, HidPollCadence.delayMs(6, false))
    }
}
