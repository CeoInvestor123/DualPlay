package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.*
import org.junit.Test

class AndroidInputRateWindowTest {
    @Test fun deduplicatesHistoryAndDelivery() {
        val w = AndroidInputRateWindow()
        w.reset(0)
        w.record(20, 7, 20_000_000, longArrayOf(10_000_000, 15_000_000))
        w.record(20, 7, 20_000_000, longArrayOf(10_000_000, 15_000_000))
        w.record(30, 7, 30_000_000, longArrayOf(15_000_000, 20_000_000, 25_000_000))
        val r = w.drain(5000)
        assertEquals(2, r.deliveries)
        assertEquals(5, r.historicalOffered)
        assertEquals(3, r.historicalUnique)
        assertEquals(5, r.samples)
        assertEquals(5.0, r.medianMs!!, .001)
        assertEquals(5.0, r.p99Ms!!, .001)
        w.record(5020, 7, 30_000_000, longArrayOf(25_000_000))
        assertEquals(0, w.result(10000).samples)
    }

    @Test fun percentilesUseTimestampsAndRejectMixedControllers() {
        val w = AndroidInputRateWindow()
        w.reset(0)
        w.record(1, 1, 10_000_000, longArrayOf(1_000_000, 2_000_000, 3_000_000))
        assertEquals(1.0, w.result(5000).medianMs!!, .001)
        assertEquals(7.0, w.result(5000).p99Ms!!, .001)
        w.record(2, 2, 11_000_000, longArrayOf())
        assertTrue(w.result(5000).deviceChanged)
        assertNull(w.result(5000).p99Ms)
        assertNull(AndroidInputRateWindow().result(5000).deviceId)
    }
}
