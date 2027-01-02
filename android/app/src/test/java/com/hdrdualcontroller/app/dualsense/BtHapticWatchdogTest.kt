package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.*
import org.junit.Test

class BtHapticWatchdogTest {
    @Test fun observedHeartbeatLossPausesAndFreshInputResumes() {
        val w = BtHapticWatchdog()
        val input = BtInputHealth.Snapshot(1_000_000_000L, 0, 0, false, 0)
        assertEquals(0, w.update(1_010_000_000L, input, true))
        assertEquals(-1, w.update(1_501_000_000L, input, true))
        assertEquals(0, w.update(1_600_000_000L, input, true))
        assertEquals(1, w.update(1_700_000_000L, input.copy(raw=1_699_000_000L),true))
    }
    @Test fun quietGamepadWithoutContinuousReportsIsNotAStall() {
        val w = BtHapticWatchdog()
        val input = BtInputHealth.Snapshot(0,0,0,false,100)
        assertEquals(0,w.update(10_000_000_000L,input,true))
    }
}
