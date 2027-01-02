package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class ManualBitratePolicyTest {
    private val cool = ThermalSnapshot(ThermalLevel.NORMAL, ThermalLevel.NORMAL, true)
    private fun level(l: ThermalLevel) = cool.observed(l)

    @Test fun requestedPresetRatesAndExplicitHighConfirmation() {
        assertEquals(listOf(17000, 29000, 58000, 92000), ManualBitratePolicy.qualityPresetsKbps)
        assertFalse(ManualBitratePolicy.requiresWarning(null))
        assertFalse(ManualBitratePolicy.requiresWarning(17000))
        assertFalse(ManualBitratePolicy.requiresWarning(29000))
        assertFalse(ManualBitratePolicy.requiresWarning(50000))
        assertTrue(ManualBitratePolicy.requiresWarning(58000))
        assertTrue(ManualBitratePolicy.requiresWarning(92000))
        assertTrue(ManualBitratePolicy.requiresWarning(64000))
        assertEquals(50000, ManualBitratePolicy.confirmedHomeMaximum(50000, 29000))
        assertEquals(58000, ManualBitratePolicy.confirmedHomeMaximum(50000, 58000))
        assertEquals(92000, ManualBitratePolicy.confirmedHomeMaximum(58000, 92000))
        assertEquals(100000, ManualBitratePolicy.confirmedHomeMaximum(100000, 92000))
    }

    @Test fun thermalGateOnlyChangesExperimentalLaunchRequests() {
        val tv = StreamDeviceClass.TV
        val phone = StreamDeviceClass.HANDHELD
        assertEquals(92000, ManualBitratePolicy.launchLimit(92000, 92000, ThermalLevel.NORMAL, tv))
        assertEquals(50000, ManualBitratePolicy.launchLimit(92000, 50000, ThermalLevel.NORMAL, tv))
        assertEquals(15000, ManualBitratePolicy.launchLimit(92000, 15000, ThermalLevel.NORMAL, tv))
        assertEquals(30000, ManualBitratePolicy.launchLimit(92000, 92000, ThermalLevel.UNKNOWN, tv))
        assertEquals(20000, ManualBitratePolicy.launchLimit(58000, 58000, ThermalLevel.LIGHT, tv))
        assertEquals(15000, ManualBitratePolicy.launchLimit(58000, 58000, ThermalLevel.MODERATE, tv))
        assertEquals(20000, ManualBitratePolicy.launchLimit(92000, 92000, ThermalLevel.MODERATE, phone))
        assertEquals(50000, ManualBitratePolicy.launchLimit(29000, 50000, ThermalLevel.MODERATE, tv))
        assertEquals(29000, BitrateAutoLogic.manualRequestKbps(29000, ManualBitratePolicy.launchLimit(29000, 50000, ThermalLevel.MODERATE, tv)))
    }

    @Test fun highLaunchRequiresMonitoringAndNormalStatus() {
        assertTrue(ManualBitratePolicy.mayStart(58000, cool))
        assertFalse(ManualBitratePolicy.mayStart(92000, cool.copy(monitored = false)))
        assertFalse(ManualBitratePolicy.mayStart(92000, level(ThermalLevel.LIGHT)))
        assertFalse(ManualBitratePolicy.mayStart(92000, level(ThermalLevel.MODERATE)))
        assertTrue(ManualBitratePolicy.mayStart(30000, ThermalSnapshot()))
        assertFalse(ManualBitratePolicy.mayStart(15000, level(ThermalLevel.CRITICAL)))
    }

    @Test fun severityStopIsStricterOnlyForHighActualLaunchRate() {
        assertFalse(ManualBitratePolicy.mustStop(92000, cool))
        assertFalse(ManualBitratePolicy.mustStop(58000, level(ThermalLevel.MODERATE)))
        assertTrue(ManualBitratePolicy.mustStop(58000, level(ThermalLevel.SEVERE)))
        assertTrue(ManualBitratePolicy.mustStop(92000, cool.copy(monitored = false)))
        assertTrue(ManualBitratePolicy.mustStop(92000, level(ThermalLevel.UNKNOWN)))
        assertFalse(ManualBitratePolicy.mustStop(40000, level(ThermalLevel.SEVERE)))
        assertFalse(ManualBitratePolicy.mustStop(29000, ThermalSnapshot()))
        assertTrue(ManualBitratePolicy.mustStop(29000, level(ThermalLevel.CRITICAL)))
    }
}
