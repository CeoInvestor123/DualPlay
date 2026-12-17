package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class HandoverWindowTest {
    @Test fun separatesMixedAndRecoveryIntervals() {
        val w = HandoverWindow()
        assertFalse(w.settling(1000, true, 0.0, 0.0, 3000.0))
        w.changed(48000)
        assertTrue(w.settling(48000, false, 77.729, 48.0, 500.0))
        assertTrue(w.settling(49000, true, 0.76, 0.0, 2800.0))
        assertTrue(w.settling(50000, true, 0.0, 0.0, 2800.0))
        assertTrue(w.settling(51000, true, 0.0, 0.0, 2800.0))
        assertFalse(w.settling(52000, true, 0.0, 0.0, 2800.0))
        assertEquals(1, w.generation)
    }
    @Test fun sustainedLossIsNotHiddenForever() {
        val w = HandoverWindow()
        w.changed(0)
        assertTrue(w.settling(10000, true, 9.0, 2.0, 1000.0))
        assertFalse(w.settling(11000, true, 9.0, 2.0, 1000.0))
        w.changed(12000)
        assertEquals(2, w.generation)
        assertTrue(w.settling(12000, false, 0.0, 0.0, null))
    }
    @Test fun radioCodesKeepUnknownAndEthernetSeparate() {
        assertEquals(0, HandoverWindow.radioCode("unknown"))
        assertEquals(3, HandoverWindow.radioCode("mobile-lte"))
        assertEquals(4, HandoverWindow.radioCode("mobile-nsa"))
        assertEquals(5, HandoverWindow.radioCode("mobile-nr"))
        assertEquals(6, HandoverWindow.radioCode("ethernet"))
    }
}
