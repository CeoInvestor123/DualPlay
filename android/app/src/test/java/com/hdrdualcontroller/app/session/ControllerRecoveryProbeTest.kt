package com.hdrdualcontroller.app.session

import org.junit.Assert.*
import org.junit.Test

class ControllerRecoveryProbeTest {
    @Test fun idleAndCachedInputAreNotRecovery() {
        val p = ControllerRecoveryProbe()
        p.begin(1000)
        assertTrue(p.isolating(3499))
        assertFalse(p.observe(ControllerRecoveryProbe.Route.HID, true, 1200))
        assertFalse(p.observe(ControllerRecoveryProbe.Route.ANDROID, false, 1300))
        assertTrue(p.canBridge(3500))
        assertTrue(p.observe(ControllerRecoveryProbe.Route.HID, true, 3500))
        assertFalse(p.observe(ControllerRecoveryProbe.Route.HID, true, 3501))
        assertTrue(p.observe(ControllerRecoveryProbe.Route.ANDROID, true, 3600))
        assertFalse(p.canBridge(3700))
        assertFalse(p.observe(ControllerRecoveryProbe.Route.HID, true, 3800))
    }
    @Test fun secondRecoveryStartsNewIsolation() {
        val p = ControllerRecoveryProbe()
        p.begin(100)
        assertTrue(p.observe(ControllerRecoveryProbe.Route.ANDROID, true, 200))
        p.begin(4000)
        assertTrue(p.isolating(4100))
        assertTrue(p.canBridge(6500))
    }
}
