package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test
import com.hdrdualcontroller.app.stream.MetricHealth.*

class MetricHealthTest {
    @Test fun honestMetrics() {
        assertEquals(UNKNOWN, MetricHealth.rtt(null, true))
        assertEquals(UNKNOWN, MetricHealth.rtt(0.0, false))
        assertEquals(GOOD, MetricHealth.rtt(29.0, true))
        assertEquals(POOR, MetricHealth.rtt(29.0, false))
        assertEquals(FAIR, MetricHealth.loss(1.0))
        assertEquals(POOR, MetricHealth.loss(15.08))
        assertEquals(POOR, MetricHealth.fps(8.0, 60))
        assertEquals(GOOD, MetricHealth.fps(59.0, 60))
        assertEquals(UNKNOWN, MetricHealth.bitrate(1000.0, 8000, 60.0, 60, 0.0))
        assertEquals(POOR, MetricHealth.bitrate(1000.0, 8000, 8.0, 60, 15.0))
    }
    @Test fun controllerTiming() {
        assertEquals(UNKNOWN, MetricHealth.controllerRate(8.0, 10, "Bluetooth", true))
        assertEquals(POOR, MetricHealth.controllerRate(20.0, 100, "Bluetooth", true))
        assertEquals(FAIR, MetricHealth.controllerRate(50.0, 100, "USB", true))
        assertEquals(GOOD, MetricHealth.controllerRate(120.0, 100, "USB", true))
        assertEquals(GOOD, MetricHealth.jitter(0.5, 100.0, 100))
        assertEquals(POOR, MetricHealth.gap(90.0, 100.0, 100))
        assertEquals(UNKNOWN, MetricHealth.battery(null))
        assertEquals(POOR, MetricHealth.battery(10))
        assertEquals(FAIR, MetricHealth.battery(20))
        assertEquals(GOOD, MetricHealth.battery(80))
    }
    @Test fun ratingsDebounceAndReset() {
        val w = MetricHealthWindow()
        assertEquals(GOOD, w.update("rtt", GOOD))
        assertEquals(GOOD, w.update("rtt", POOR))
        assertEquals(POOR, w.update("rtt", POOR))
        assertEquals(UNKNOWN, w.update("rtt", UNKNOWN))
        assertEquals(GOOD, w.update("rtt", GOOD))
        w.clear()
        assertEquals(FAIR, w.update("rtt", FAIR))
    }
}
