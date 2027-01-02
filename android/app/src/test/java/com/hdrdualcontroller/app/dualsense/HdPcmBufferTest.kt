package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.*
import org.junit.Test

class HdPcmBufferTest {
    @Test fun quantizationIsSymmetricAndPreservesQuietTransients() {
        for(value in 0..32767) assertEquals(HdPcmBuffer.quantize(value, 1f), -HdPcmBuffer.quantize(-value, 1f))
        assertEquals(-127, HdPcmBuffer.quantize(-32768, 1f))
        assertEquals(127, HdPcmBuffer.quantize(32767, 1f))
        assertEquals(2, HdPcmBuffer.quantize(457, 1f))
        assertEquals(-2, HdPcmBuffer.quantize(-457, 1f))
        for(value in -8..8) assertEquals(0, HdPcmBuffer.quantize(value,4f))
    }

    @Test fun continuousTenMsPacketsPreserveEverySampleWithBlockingGateAndEightMsWrites() {
        for (block in listOf(32,64)) {
            val queue = HdPcmBuffer()
            val packetNs = 10_000_000L
            val period = block * 1_000_000_000L / 3000
            val sendNs = 8_000_000L
            val out = ByteArray(block * 2)
            val times = LongArray(block)
            val total = 300_000 // 100 s of continuous PCM
            var nextPacket = 0L
            var nextSend = 0L
            var nominal = 0L
            var produced = 0
            var consumed = 0
            var active = false
            var padding = 0
            var now = 0L
            fun produceThrough(t: Long) {
                while (produced < total && nextPacket <= t) {
                    repeat(30) {
                        queue.add((produced % 251 - 125).toByte(), (125 - produced % 251).toByte(), nextPacket)
                        produced++
                    }
                    nextPacket += packetNs
                }
            }
            while (consumed < total) {
                produceThrough(now)
                if (!queue.ready(now, block, !active) || (active && now < nextSend)) { now += 100_000L; continue }
                if (!active) { nominal = now; nextSend = now; active = true }
                else if(now - nominal > period && queue.size <= block) nominal = now
                // Restore the original 20 ms transport-gate contention every second.
                val mod = now % 1_000_000_000L
                if(block == 32 && mod < 20_000_000L) {
                    now += 20_000_000L - mod
                    produceThrough(now)
                }
                val n = queue.take(out,times)
                for (i in 0 until n) {
                    assertEquals((consumed % 251 - 125).toByte(), out[i * 2])
                    assertEquals((125 - consumed % 251).toByte(), out[i * 2 + 1])
                    consumed++
                }
                if(n < block) assertEquals(total, consumed)
                padding += block - n
                nominal += period
                nextSend = HapticSendCadence.nextAt(nominal, now, now + sendNs, period)
                now += sendNs
            }
            assertEquals(0L, queue.overflow)
            assertEquals(total, consumed)
            assertEquals((block - total % block) % block, padding)
            assertTrue(now < 100_200_000_000L)
        }
    }

    @Test fun repeatedLongWritesRecoverWithoutGrowingTheQueueBeyond40ms() {
        for (stallMs in listOf(30L, 45L, 60L)) {
            val block = 64
            val q = HdPcmBuffer()
            val period = block * 1_000_000_000L / 3000
            val total = 300_000
            var produced = 0
            var delivered = 0
            var lastId = -1L
            var packet = 0L
            var now = 0L
            var nominal = 0L
            var due = 0L
            var active = false
            var nextStall = 1_000_000_000L
            var stalls = 0
            val out = ByteArray(block * 2)
            val times = LongArray(block)
            val ids = LongArray(block)
            fun produceThrough(t: Long) {
                while(produced < total && packet <= t) {
                    repeat(30) {
                        q.add((produced % 251 - 125).toByte(), (125 - produced % 251).toByte(), packet, produced.toLong())
                        produced++
                    }
                    packet += 10_000_000L
                }
                assertTrue(q.size <= HdPcmBuffer.MAX_QUEUE_FRAMES)
            }
            while(delivered + q.overflow < total) {
                produceThrough(now)
                if(!q.ready(now, block, !active) || (active && now < due)) {
                    now += 100_000L
                    assertTrue(now < 101_000_000_000L)
                    continue
                }
                if(!active) { nominal = now; active = true }
                else if(now - nominal > period && q.size <= block) nominal = now
                val n = q.take(out, times, ids)
                for(i in 0 until n) {
                    assertTrue(ids[i] > lastId)
                    assertEquals((ids[i] % 251 - 125).toByte(), out[i * 2])
                    assertEquals((125 - ids[i] % 251).toByte(), out[i * 2 + 1])
                    lastId = ids[i]
                }
                delivered += n
                // The buffer is still filled concurrently while the report is in flight.
                val write = if(now >= nextStall) {
                    nextStall += 1_000_000_000L
                    stalls++
                    stallMs * 1_000_000L
                } else 8_000_000L
                val completed = now + write
                produceThrough(completed)
                nominal += period
                due = HapticSendCadence.nextAt(nominal, now, completed, period)
                now = completed
            }
            assertTrue(stalls >= 99)
            assertEquals(total.toLong(), delivered + q.overflow)
            assertEquals(total - 1L, lastId)
            assertTrue(now < 100_200_000_000L)
            if(stallMs == 30L) assertEquals(0L, q.overflow)
            else assertTrue("Long continuous outages must evict oldest data at the hard cap", q.overflow > 0L)
        }
    }

    @Test fun shortTransientIsNotPaddedUntilEffectEndsAndSilenceIsNotDropped() {
        val q = HdPcmBuffer()
        repeat(30) { q.add(if(it == 0) 127.toByte() else 0, 0, 10L) }
        assertFalse(q.ready(10L + 20_000_000L,32,true))
        assertTrue(q.ready(10L + HdPcmBuffer.END_GAP_NS,32,true))
        val out = ByteArray(64) { 1 }
        assertEquals(30,q.take(out, LongArray(32)))
        assertEquals(127.toByte(),out[0])
        assertTrue(out.drop(1).all { it == 0.toByte() })
        assertFalse(q.ready(100_000_000L,32,false))
    }

    @Test fun gapsDoNotInsertMidEffectSilenceAndOnlyOldestFramesAreEvicted() {
        val q = HdPcmBuffer()
        repeat(30) { q.add(42, -42, 1L, it.toLong()) }
        assertFalse(q.ready(35_000_001L,64,true))
        repeat(42) { q.add(43, -43, 35_000_001L, (30+it).toLong()) }
        assertTrue(q.ready(35_000_001L,64,true))
        val data = ByteArray(128)
        val ids = LongArray(64)
        assertEquals(64,q.take(data,LongArray(64),ids))
        assertEquals((0L..63L).toList(),ids.toList())
        assertEquals(42.toByte(),data[0]); assertEquals((-42).toByte(),data[1])
        assertEquals(43.toByte(),data[60]); assertEquals((-43).toByte(),data[61])
        q.clear()
        repeat(220) { q.add(1,-1,100_000_000L,it.toLong()) }
        assertEquals(HdPcmBuffer.MAX_QUEUE_FRAMES,q.size)
        assertEquals(100L,q.overflow)
        q.take(data,LongArray(64),ids)
        assertEquals(100L,ids[0])
        assertEquals(163L,ids[63])
        assertEquals(56,q.discardExpired(250_000_000L,120_000_000L))
        assertEquals(0,q.size)
    }

    @Test fun enhancementPreservesStereoWaveformAndNeverAmplifiesBeyondPeak() {
        val pcm = byteArrayOf(0, 125, 0, -125) // +32000, -32000
        assertTrue(HdPcmBuffer.frameGain(pcm,1f,0f) in 1f..1.03f)
        val gain = HdPcmBuffer.frameGain(pcm,1f,1f)
        assertEquals(1.5f, gain, 0.001f)
        assertTrue(HdPcmBuffer.quantize(32000,gain) in 97..126)
        assertEquals(-HdPcmBuffer.quantize(32000,gain), HdPcmBuffer.quantize(-32000,gain))
    }

    @Test fun testPatternChannelsAlternateWithNineSilentFramesBetweenClicks() {
        val frames = (0 until 200).map(HdHapticsPattern::frame)
        assertEquals(20,frames.count { frame -> frame.any { it != 0.toByte() } })
        assertTrue(frames[0].indices.filter { it % 4 >= 2 }.all { frames[0][it] == 0.toByte() })
        assertTrue(frames[10].indices.filter { it % 4 < 2 }.all { frames[10][it] == 0.toByte() })
    }

    @Test fun overflowAndClearAreExplicit() {
        val q = HdPcmBuffer(4)
        repeat(5) { q.add(it.toByte(), 0, it.toLong()) }
        assertEquals(1L,q.overflow)
        val out = ByteArray(4)
        assertEquals(2,q.take(out,LongArray(2)))
        assertEquals(1.toByte(),out[0])
        assertEquals(2.toByte(),out[2])
        assertEquals(2,q.clear())
    }

    @Test fun emulatedMotorQueuePreservesPulseBeforeStop() {
        val q = EmulatedMotorQueue()
        q.offer(0,0); q.offer(220,12); q.offer(0,0); q.offer(0,0)
        assertEquals(EmulatedMotorQueue.Motors(0,0),q.poll())
        assertEquals(EmulatedMotorQueue.Motors(220,12),q.poll())
        assertEquals(EmulatedMotorQueue.Motors(0,0),q.poll())
        assertNull(q.poll())
        assertEquals(1L,q.duplicates)
        assertEquals(0L,q.overflow)
    }

    @Test fun latencyCountsActualSamplesNotAttemptedReports() {
        val s = HapticLatency()
        for(i in 1..100) s.record(i * 1_000_000L)
        assertEquals("samples=100 avg_us=50500 p95_us=95000 max_us=100000",s.summary())
    }
}
