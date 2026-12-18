package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.*
import org.junit.Test

class HidTransportGateTest {
    @Test fun optionalOutputYieldsWhileReadOwnsTransport() {
        assertTrue(HidTransportGate.beginRead())
        try {
            val result = java.util.concurrent.FutureTask<Boolean> {
                val acquired = HidTransportGate.tryOutput()
                if (acquired) HidTransportGate.end()
                acquired
            }
            Thread(result).start()
            assertFalse(result.get(2, java.util.concurrent.TimeUnit.SECONDS))
        } finally { HidTransportGate.end() }
        assertTrue(HidTransportGate.tryOutput())
        HidTransportGate.end()
    }
}
