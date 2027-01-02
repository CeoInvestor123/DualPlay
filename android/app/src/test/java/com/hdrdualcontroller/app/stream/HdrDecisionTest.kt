package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class HdrDecisionTest {
    @Test fun main10DoesNotRequireDisplayReport() {
        assertTrue(HdrDecision.allowRequestedHdr(main10 = true, hardwareHevc = true, force = false))
        assertFalse(HdrDecision.allowRequestedHdr(main10 = false, hardwareHevc = true, force = false))
    }
    @Test fun forceRequiresHardwareHevc() {
        assertTrue(HdrDecision.allowRequestedHdr(main10 = false, hardwareHevc = true, force = true))
        assertFalse(HdrDecision.allowRequestedHdr(main10 = false, hardwareHevc = false, force = true))
    }
}
