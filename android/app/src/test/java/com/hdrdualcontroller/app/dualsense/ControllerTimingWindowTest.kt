package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.*
import org.junit.Test

class ControllerTimingWindowTest {
    @Test fun regularSamples() {
        val w = ControllerTimingWindow()
        repeat(101) { w.record(it * 4_000_000L) }
        val s = w.snapshot(400_000_000L)
        assertEquals(101, s.samples)
        assertEquals(250.0, s.rateHz!!, 0.001)
        assertEquals(4.0, s.maxIntervalMs!!, 0.001)
        assertEquals(0.0, s.jitterMs!!, 0.001)
    }
    @Test fun variableIntervals() {
        val w = ControllerTimingWindow()
        listOf(0L, 2_000_000L, 8_000_000L).forEach { w.record(it) }
        val s = w.snapshot(8_000_000L)
        assertEquals(250.0, s.rateHz!!, 0.001)
        assertEquals(6.0, s.maxIntervalMs!!, 0.001)
        assertEquals(2.0, s.jitterMs!!, 0.001)
    }
    @Test fun idleGapInflatesWindowMetricsButActiveMotionStaysHonest() {
        val w = ControllerTimingWindow()
        repeat(21) { w.record(it * 8_000_000L) }
        w.record(160_000_000L + 800_000_000L)
        repeat(20) { w.record(960_000_000L + it * 8_000_000L) }
        val s = w.snapshot(1_120_000_000L)
        assertTrue(s.rateHz!! < 50.0)
        assertEquals(800.0, s.maxIntervalMs!!, 0.001)
        assertEquals(1, s.idleGaps)
        assertEquals(125.0, s.activeRateHz!!, 0.5)
        assertEquals(8.0, s.activeMaxIntervalMs!!, 0.001)
        assertTrue(s.activeJitterMs!! < 0.1)
    }
    @Test fun duplicateExpiryAndReset() {
        val w = ControllerTimingWindow()
        w.record(1L)
        w.record(1L)
        assertEquals(1, w.snapshot(1L).samples)
        assertNull(w.snapshot(1L).rateHz)
        assertEquals(0, w.snapshot(6_000_000_000L).samples)
        w.record(7_000_000_000L)
        w.reset()
        assertEquals(0, w.snapshot(7_000_000_000L).samples)
    }
}
