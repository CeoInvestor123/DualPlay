package com.hdrdualcontroller.app.session

import org.junit.Assert.*
import org.junit.Test

class ControllerProcessingPolicyTest {
    @Test fun fastTargetAndFallback() {
        assertEquals(1000, ControllerProcessingPolicy.ceiling(0, 0, 0.1, false))
        assertEquals(1000, ControllerProcessingPolicy.ceiling(0, 0, 0.5, false))
        assertEquals(500, ControllerProcessingPolicy.ceiling(0, 0, 0.65, false))
        assertEquals(1000, ControllerProcessingPolicy.ceiling(1000, 0, 0.1, false))
        assertEquals(250, ControllerProcessingPolicy.ceiling(1000, 2, 0.1, false))
        assertEquals(250, ControllerProcessingPolicy.ceiling(1000, 0, 0.1, true))
        assertEquals(250, ControllerProcessingPolicy.ceiling(1000, 0, 1.1, false))
        assertEquals(125, ControllerProcessingPolicy.ceiling(1000, 3, 0.1, false))
        assertEquals(125, ControllerProcessingPolicy.ceiling(125, 2, 0.1, true))
    }
    @Test fun immediateLocalRequiresHealthyAuto() {
        assertTrue(ControllerProcessingPolicy.immediateLocal(true, 0, 0, 0.1, false, false))
        assertFalse(ControllerProcessingPolicy.immediateLocal(false, 0, 0, 0.1, false, false))
        assertFalse(ControllerProcessingPolicy.immediateLocal(true, 125, 0, 0.1, false, false))
        assertFalse(ControllerProcessingPolicy.immediateLocal(true, 0, 1, 0.1, false, false))
        assertFalse(ControllerProcessingPolicy.immediateLocal(true, 0, 0, 0.65, false, false))
        assertFalse(ControllerProcessingPolicy.immediateLocal(true, 0, 0, 0.1, true, false))
        assertFalse(ControllerProcessingPolicy.immediateLocal(true, 0, 0, 0.1, false, true))
    }
    @Test fun eventDeliveryIsIndependentOfProcessingCeiling() {
        assertTrue(ControllerProcessingPolicy.unbufferedAllowed(0, false))
        assertTrue(ControllerProcessingPolicy.unbufferedAllowed(2, false))
        assertFalse(ControllerProcessingPolicy.unbufferedAllowed(3, false))
        assertFalse(ControllerProcessingPolicy.unbufferedAllowed(0, true))
    }
    @Test fun intentionalWaitDoesNotCauseBackoff() {
        assertFalse(ControllerProcessingPolicy.workerLate(9_000_000L, 8L))
        assertTrue(ControllerProcessingPolicy.workerLate(10_000_000L, 1L))
        assertEquals(500, ControllerProcessingPolicy.ceiling(1000, 0, 0.75, false))
        assertEquals(500, ControllerProcessingPolicy.ceiling(1000, 1, 0.1, false))
    }
    @Test fun pendingInputCanOnlyBeSentAtOrAfterItsDeadline() {
        assertFalse(ControllerProcessingPolicy.pendingDue(1_999_999L, 1_000_000L, 1L))
        assertTrue(ControllerProcessingPolicy.pendingDue(2_000_000L, 1_000_000L, 1L))
        assertTrue(ControllerProcessingPolicy.pendingDue(3_000_000L, 1_000_000L, 1L))
        assertFalse(ControllerProcessingPolicy.pendingDue(0L, 1_000_000L, 0L))
    }
    @Test fun historyIsBoundedAndFresh() {
        assertEquals(0, ControllerProcessingPolicy.historyStart(3))
        assertEquals(0, ControllerProcessingPolicy.historyStart(20))
        assertEquals(8, ControllerProcessingPolicy.historyStart(40))
        assertTrue(ControllerProcessingPolicy.recentHistory(90, 100, 110))
        assertTrue(ControllerProcessingPolicy.recentHistory(70, 100, 110))
        assertFalse(ControllerProcessingPolicy.recentHistory(60, 100, 110))
        assertFalse(ControllerProcessingPolicy.recentHistory(100, 100, 110))
        assertFalse(ControllerProcessingPolicy.recentHistory(90, 100, 89))
    }
}
