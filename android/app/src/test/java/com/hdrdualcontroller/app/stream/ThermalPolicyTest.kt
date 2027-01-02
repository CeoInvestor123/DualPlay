package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class ThermalPolicyTest {
    private fun loaded(level: Int = 30000) = AutoHistory(
        level, 610, 0.0, 0.0, level, 2, 120, 0, true, 123L, 0, true)
    private fun local(history: AutoHistory? = null) = AutoInputs(
        false, AutoTransport.WIFI, 866, -45, 5180, 1920, 1080, 60, history,
        qualityPriority = true, deviceClass = StreamDeviceClass.TV,
        thermalLevel = ThermalLevel.NORMAL)

    @Test fun coolLoadedEvidenceNeverExceedsThirtyMbps() {
        assertEquals(30000, BitrateAutoLogic.decide(local()).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(local(loaded())).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(local(loaded(35000))).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(local(loaded(40000))).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(local(loaded(45000)).copy(deviceClass = StreamDeviceClass.HANDHELD)).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(local(loaded()).copy(qualityPriority = false)).kbps)
        assertEquals(25000, BitrateAutoLogic.decide(local(loaded()).copy(userCapKbps = 25000)).kbps)
    }

    @Test fun noHigherProbeOnQuietShortUnknownOrMismatchedEvidence() {
        val h = loaded()
        assertEquals(30000, BitrateAutoLogic.decide(local(h.copy(peakMeasuredKbps = 1000))).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(local(h.copy(durationSec = 299))).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(local(h.copy(thermalMonitored = false))).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(local(h).copy(thermalLevel = ThermalLevel.UNKNOWN)).kbps)
        assertEquals(30000, BitrateAutoLogic.decide(local(BitRateNetworkMismatch(h))).kbps)
        assertTrue(BitrateAutoLogic.decide(local(h).copy(linkMbps = 150, rssi = -72)).kbps <= 15000)
        assertTrue(BitrateAutoLogic.decide(local(h).copy(height = 720, width = 1280)).kbps <= 15000)
        // Low scene demand holds an earned cap but is not a reason to grow it.
        assertEquals(30000, BitrateAutoLogic.decide(local(loaded(35000).copy(peakMeasuredKbps = 1000))).kbps)
    }

    private fun BitRateNetworkMismatch(h: AutoHistory) =
        BitrateAutoLogic.localHistoryForNetwork(h, 456L, true)

    @Test fun thermalAndProcessingGuardsDoNotChangeManualOrAwayLimits() {
        val i = local(loaded())
        assertEquals(15000, BitrateAutoLogic.decide(i.copy(thermalLevel = ThermalLevel.MODERATE)).kbps)
        assertEquals(10000, BitrateAutoLogic.decide(i.copy(thermalLevel = ThermalLevel.SEVERE)).kbps)
        assertEquals(15000, BitrateAutoLogic.decide(local(loaded().copy(thermalPeakCode = 2))).kbps)
        assertEquals(20000, BitrateAutoLogic.decide(local(loaded().copy(processingPressure = true))).kbps)
        assertTrue(BitrateAutoLogic.decide(i.copy(away = true, homeUploadMbps = 10.0, thermalLevel = ThermalLevel.SEVERE)).kbps <= 8000)
        assertEquals(15000, BitrateAutoLogic.manualRequestKbps(15000, 50000))
    }

    @Test fun sustainedCongestionCutsAndRecoveryIsBounded() {
        val h = loaded(35000)
        assertTrue(BitrateAutoLogic.decide(local(h.copy(avgLossPercent = 2.0))).kbps < 30000)
        assertTrue(BitrateAutoLogic.decide(local(h.copy(rttMs = 12))).kbps < 30000)
        val recovered = loaded(15000)
        assertEquals(17000, BitrateAutoLogic.decide(local(recovered)).kbps)
    }

    @Test fun actualThermalSeverityAndPressureAreSeparateSignals() {
        val cool = ThermalSnapshot(ThermalLevel.NORMAL, ThermalLevel.NORMAL, true)
        assertTrue(ThermalPolicy.allowsHighProbe(cool))
        val hot = cool.observed(ThermalLevel.MODERATE).observed(ThermalLevel.NORMAL)
        assertEquals(ThermalLevel.MODERATE, hot.peak)
        assertFalse(ThermalPolicy.allowsHighProbe(hot))
        assertFalse(ThermalPolicy.allowsHighProbe(cool.observed(ThermalLevel.UNKNOWN)))
        assertTrue(ThermalPolicy.bypassFsr(ThermalLevel.MODERATE))
        assertFalse(ThermalPolicy.stopStream(ThermalLevel.SEVERE))
        assertTrue(ThermalPolicy.stopStream(ThermalLevel.CRITICAL))
        val awayPressure = StreamProcessingPressure()
        repeat(10) { assertFalse(awayPressure.sample(true, 28.0, 5.0, away = true)) }
        repeat(4) { assertFalse(awayPressure.sample(true, 28.0, 16.5, away = true)) }
        assertTrue(awayPressure.sample(true, 28.0, 16.5, away = true))
        val pressure = StreamProcessingPressure()
        repeat(4) { assertFalse(pressure.sample(true, 18.0, 4.9)) }
        assertFalse(pressure.sample(true, 2.0, 4.9))
        repeat(4) { assertFalse(pressure.sample(true, 18.0, 4.9)) }
        assertTrue(pressure.sample(true, 18.0, 4.9))
        assertFalse(pressure.sample(true, 18.0, 4.9))
        assertTrue(pressure.sustained)
    }
}
