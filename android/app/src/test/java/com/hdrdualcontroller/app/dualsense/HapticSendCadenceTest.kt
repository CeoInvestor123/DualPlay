package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Test

class HapticSendCadenceTest {
    @Test fun healthyCadenceIsUnchanged() {
        assertEquals(100L, HapticSendCadence.nextAt(100, 20, 100))
    }
    @Test fun slowSendsCannotCreateCatchUpBursts() {
        assertEquals(140L, HapticSendCadence.nextAt(100, 90, 100))
        assertEquals(250L, HapticSendCadence.nextAt(100, 200, 100))
    }
}
