package com.hdrdualcontroller.app.session

import org.junit.Assert.*
import org.junit.Test

class AnalogRecoveryBeta25Test {
    @Test fun realAndroidInputRelaxesOnlyAnalogCeiling() {
        val probe = ControllerRecoveryProbe()
        assertFalse(probe.analogConservative(0))
        probe.begin(100)
        assertTrue(probe.analogConservative(2600))
        assertFalse(probe.observe(ControllerRecoveryProbe.Route.ANDROID, false, 2700))
        assertTrue(probe.observe(ControllerRecoveryProbe.Route.ANDROID, true, 3000))
        assertTrue(probe.analogConservative(5499))
        assertFalse(probe.analogConservative(5500))
        assertTrue(probe.conservative)
        assertFalse(probe.canBridge(5500))
        probe.begin(6000)
        assertTrue(probe.analogConservative(8500))
    }
}
