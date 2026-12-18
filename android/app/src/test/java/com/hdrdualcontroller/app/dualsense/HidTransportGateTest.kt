package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.*
import org.junit.Test

class HidTransportGateTest {
    @Test fun homeStatusYieldsToEveryActiveStreamMonitor() {
        HidTransportGate.streamStarted()
        HidTransportGate.streamStarted()
        try {
            assertFalse(HidTransportGate.beginStatusRead())
            assertTrue(HidTransportGate.beginRead())
            HidTransportGate.end()
        } finally { HidTransportGate.streamStopped() }
        try {
            assertFalse(HidTransportGate.beginStatusRead())
        } finally { HidTransportGate.streamStopped() }
        assertTrue(HidTransportGate.beginStatusRead())
        HidTransportGate.end()
    }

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
