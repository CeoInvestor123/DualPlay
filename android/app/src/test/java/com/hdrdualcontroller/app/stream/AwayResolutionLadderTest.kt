// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class AwayResolutionLadderTest {
    @Test fun downAfterTwoSecondsFloorAndRecoverAfterFifteen() {
        val l = AwayResolutionLadder(1080, 10000)
        fun sample(t: Long, h: Int, b: Double?, loss: Double?, rtt: Double?) = l.observe(t, h, b, loss, rtt, 10000, true)
        assertNull(sample(0,1080,9000.0,0.1,28.0))
        assertNull(sample(1000,1080,4000.0,3.0,120.0))
        assertNull(sample(2000,1080,4000.0,3.0,120.0))
        assertEquals(720,sample(3000,1080,4000.0,3.0,120.0)!!.height)
        assertNull(sample(4000,720,null,null,280.0))
        assertNull(sample(5000,720,null,null,280.0))
        assertEquals(540,sample(6000,720,null,null,280.0)!!.height)
        for(i in 7L..9L) assertNull(l.observe(i*1000,540,1300.0,3.0,280.0,10000,true,2000))
        for(i in 10L..24L) assertNull(sample(i*1000,540,1300.0,0.1,28.0))
        assertEquals(720,sample(25000,540,1300.0,0.1,28.0)!!.height)
        for(i in 26L..40L) assertNull(sample(i*1000,720,6500.0,0.1,28.0))
        assertEquals(1080,sample(41000,720,6500.0,0.1,28.0)!!.height)
    }
    @Test fun noAdaptationForDisabledOrMissingEvidenceAndNoBlindStaticDownshift() {
        val l = AwayResolutionLadder(1080, 10000)
        for(i in 0L..10L) assertNull(l.observe(i*1000,1080,100.0,0.0,28.0,null,true))
        for(i in 11L..20L) assertNull(l.observe(i*1000,1080,200.0,100.0,280.0,null,false))
        for(i in 21L..31L) assertNull(l.observe(i*1000,1080,null,null,null,null,true))
    }
    @Test fun userCeilingAndSafeBitrate() {
        val l = AwayResolutionLadder(720, 6300)
        for(i in 0L..5L) assertNull(l.observe(i*1000,720,6200.0,0.0,22.0,10000,true))
        l.observe(6000,720,1000.0,10.0,100.0,null,true)
        l.observe(7000,720,1000.0,10.0,100.0,null,true)
        val next = l.observe(8000,720,1000.0,10.0,100.0,null,true)!!
        assertEquals(540,next.height); assertEquals(2000,next.kbps)
    }
    @Test fun adaptiveMinimumSelectsRungsWithoutChangingAutoDefault() {
        for(floor in listOf(360, 540, 720, 1080)) {
            val l = AwayResolutionLadder(1080, 10000, floor)
            var height = 1080
            var timestamp = 0L
            while(height > floor) {
                assertNull(l.observe(timestamp, height, 1200.0, 5.0, 120.0, null, true))
                assertNull(l.observe(timestamp+1000, height, 1200.0, 5.0, 120.0, null, true))
                val request = l.observe(timestamp+2000, height, 1200.0, 5.0, 120.0, null, true)!!
                assertEquals(listOf(360,540,720,1080).last { it < height }, request.height)
                assertTrue(request.kbps <= 10000)
                height = request.height; timestamp += 3000
            }
            for(i in 0L..4L) assertNull(l.observe(timestamp+i*1000, height, 1200.0, 5.0, 120.0, null,true,2000))
            assertEquals(floor,l.effectiveFloor)
            if(floor == 360) {
                timestamp += 5000
                for(i in 0L..14L) assertNull(l.observe(timestamp+i*1000,360,1300.0,0.1,25.0,10000,true))
                assertEquals(540,l.observe(timestamp+15000,360,1300.0,0.1,25.0,10000,true)!!.height)
            }
        }
        assertEquals(540,AwayResolutionLadder(1080,10000).effectiveFloor)
        assertEquals(720,AwayResolutionLadder(720,10000,1080).effectiveFloor)
        assertEquals(540,AwayResolutionLadder(1080,10000,999).effectiveFloor)
    }
    @Test fun collapseCutsBitrateAndRecoversFromReducedRequest() {
        val l = AwayResolutionLadder(1080, 10000)
        assertNull(l.observe(0,1080,9500.0,.1,28.0,null,true,10000))
        assertNull(l.observe(1000,1080,3400.0,1.0,176.0,null,true,10000))
        assertNull(l.observe(2000,1080,3400.0,1.0,176.0,null,true,10000))
        val down = l.observe(3000,1080,3400.0,1.0,176.0,null,true,10000)!!
        assertEquals(720,down.height); assertEquals(4080,down.kbps)
        for(i in 4L..18L) assertNull(l.observe(i*1000,720,3400.0,.1,28.0,null,true,4080))
        assertEquals(1080,l.observe(19000,720,3400.0,.1,28.0,null,true,4080)!!.height)
        val retry = l.transportFailure(1080,10000,3400.0,null)!!
        assertEquals(720,retry.height); assertEquals(4080,retry.kbps)
    }
    @Test fun repeatedBurstWithFlatRttUsesRecentHealthyDelivery() {
        val l = AwayResolutionLadder(1080, 10000)
        for(i in 0L..4L) assertNull(l.observe(i*1000,1080,6200.0,0.0,29.0,null,true,10000,0.0))
        assertNull(l.observe(5000,1080,2200.0,0.0,29.0,null,true,10000,4.0))
        for(i in 6L..9L) assertNull(l.observe(i*1000,1080,6200.0,0.0,29.0,null,true,10000,0.0))
        val down = l.observe(10000,1080,2200.0,0.0,29.0,null,true,10000,5.0)!!
        assertEquals(720,down.height); assertEquals(6000,down.kbps)
        for(i in 11L..13L) assertNull(l.observe(i*1000,720,3500.0,0.0,29.0,null,true,6000,0.0))
        assertNull(l.observe(14000,720,3500.0,3.0,29.0,null,true,6000,2.0))
        assertNull(l.observe(15000,720,3500.0,3.0,29.0,null,true,6000,2.0))
        val lower = l.observe(16000,720,3500.0,3.0,29.0,null,true,6000,2.0)!!
        assertEquals(540,lower.height); assertEquals(4000,lower.kbps)
    }
    @Test fun cleanFifteenSecondsRaiseRateAtFixedResolution() {
        val l = AwayResolutionLadder(1080, 10000, 1080)
        for(i in 0L..14L) assertNull(l.observe(i*1000,1080,3900.0,.1,28.0,null,true,4000))
        val up = l.observe(15000,1080,3900.0,.1,28.0,null,true,4000)!!
        assertEquals(1080,up.height); assertEquals(4800,up.kbps)
    }
    @Test fun retryWindowAndExplicitStops() {
        val retry = AwayRetryWindow()
        assertFalse(retry.canRetry(0))
        retry.begin(1000)
        assertTrue(retry.canRetry(11000))
        retry.markAttemptStarted(12000)
        retry.begin(13000)
        assertTrue(retry.canRetry(16000))
        assertFalse(retry.canRetry(42000))
        assertTrue(AwayRetryWindow.transientQuit(10,false))
        assertTrue(AwayRetryWindow.transientQuit(4,true))
        assertFalse(AwayRetryWindow.transientQuit(4,false))
        for(reason in listOf(1,6,12,13)) assertFalse(AwayRetryWindow.transientQuit(reason,true))
        retry.clear(); assertFalse(retry.active)
    }
    @Test fun bluetoothTransactionParserAcceptsExistingDecimalAndInteger() {
        assertEquals(42.0 to 64.5, SessionReportStats.bluetoothLatency("input report read latency over Bluetooth: avg 42.0 ms, max 64.5 ms"))
        assertEquals(28.0 to 60.0, SessionReportStats.bluetoothLatency("input report read latency over Bluetooth: avg 28 ms, max 60 ms"))
    }
    @Test fun frozenCountersAndAckAgeAreStaleAfterTwoSeconds() {
        val f = AwayTelemetryFreshness()
        assertTrue(f.observe(0,100,300,10,1,0,25.0,1).rtt)
        val changed = f.observe(1000,100,300,10,2,0,29.0,2)
        assertEquals(4.0,changed.variation!!,.001); assertTrue(changed.pcmFresh)
        val stale = f.observe(3000,100,300,10,2,2000,29.0,2)
        assertFalse(stale.rtt); assertFalse(stale.video); assertFalse(stale.decode)
        assertFalse(stale.packets); assertNull(stale.variation); assertFalse(stale.pcmFresh)
        val recovered = f.observe(4000,200,500,20,3,0,28.0)
        assertTrue(recovered.rtt); assertTrue(recovered.video); assertTrue(recovered.decode)
    }
}
