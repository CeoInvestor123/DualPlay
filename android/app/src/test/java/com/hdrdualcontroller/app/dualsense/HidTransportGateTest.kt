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
    @Test fun reportCallbackCanWaitWithoutHoldingUpPcmOrTriggerOutput() {
        assertTrue(HidTransportGate.beginReportRequest(false))
        // Submission returns but the report callback has not arrived.
        HidTransportGate.end()
        try {
            val send = java.util.concurrent.FutureTask<Boolean> {
                val ok = HidTransportGate.tryFeedbackOutput()
                if(ok) HidTransportGate.end()
                ok
            }
            Thread(send).start()
            assertTrue(send.get(2, java.util.concurrent.TimeUnit.SECONDS))
            assertFalse(HidTransportGate.beginReportRequest(false))
        } finally { HidTransportGate.finishReportRequest() }
        assertTrue(HidTransportGate.beginReportRequest(false))
        HidTransportGate.end()
        HidTransportGate.finishReportRequest()
    }

    @Test fun inputSubmissionDoesNotWaitBehindOutput() {
        assertTrue(HidTransportGate.tryFeedbackOutput())
        try {
            val attempt = java.util.concurrent.FutureTask<Boolean> {
                val acquired = HidTransportGate.beginReportRequest(false)
                if(acquired) { HidTransportGate.end(); HidTransportGate.finishReportRequest() }
                acquired
            }
            Thread(attempt).start()
            assertFalse(attempt.get(1,java.util.concurrent.TimeUnit.SECONDS))
        } finally { HidTransportGate.end() }
        assertTrue(HidTransportGate.beginReportRequest(false))
        HidTransportGate.end()
        HidTransportGate.finishReportRequest()
    }
}
