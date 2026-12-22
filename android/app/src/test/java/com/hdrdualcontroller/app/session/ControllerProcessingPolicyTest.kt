package com.hdrdualcontroller.app.session

import org.junit.Assert.*
import org.junit.Test

class ControllerProcessingPolicyTest {
    @Test fun fastTargetAndFallback() {
        assertEquals(1000, ControllerProcessingPolicy.ceiling(0, 0, 0.1, false))
        assertEquals(500, ControllerProcessingPolicy.ceiling(0, 0, 0.5, false))
        assertEquals(1000, ControllerProcessingPolicy.ceiling(1000, 0, 0.1, false))
        assertEquals(250, ControllerProcessingPolicy.ceiling(1000, 2, 0.1, false))
        assertEquals(250, ControllerProcessingPolicy.ceiling(1000, 0, 0.1, true))
        assertEquals(250, ControllerProcessingPolicy.ceiling(1000, 0, 1.1, false))
        assertEquals(125, ControllerProcessingPolicy.ceiling(1000, 3, 0.1, false))
        assertEquals(125, ControllerProcessingPolicy.ceiling(125, 2, 0.1, true))
    }
    @Test fun intentionalWaitDoesNotCauseBackoff() {
        assertFalse(ControllerProcessingPolicy.workerLate(9_000_000L, 8L))
        assertTrue(ControllerProcessingPolicy.workerLate(10_000_000L, 1L))
        assertEquals(500, ControllerProcessingPolicy.ceiling(1000, 0, 0.75, false))
        assertEquals(500, ControllerProcessingPolicy.ceiling(1000, 1, 0.1, false))
    }
    @Test fun historyIsBoundedAndFresh() {
        assertEquals(0, ControllerProcessingPolicy.historyStart(3))
        assertEquals(12, ControllerProcessingPolicy.historyStart(20))
        assertTrue(ControllerProcessingPolicy.recentHistory(90, 100, 110))
        assertFalse(ControllerProcessingPolicy.recentHistory(80, 100, 110))
        assertFalse(ControllerProcessingPolicy.recentHistory(100, 100, 110))
        assertFalse(ControllerProcessingPolicy.recentHistory(90, 100, 89))
    }
}
