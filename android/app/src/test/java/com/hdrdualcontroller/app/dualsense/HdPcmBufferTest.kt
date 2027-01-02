package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.*
import org.junit.Test

class HdPcmBufferTest {
    @Test fun naturalConversionIsBitTransparentForEveryInt16Value() {
        for (value in -32768..32767) assertEquals(value shr 8, HdPcmBuffer.quantize(value, 1f))
        assertEquals(-128, HdPcmBuffer.quantize(-32768, 1f))
        assertEquals(127, HdPcmBuffer.quantize(32767, 1f))
    }

    @Test fun continuousTenMsPacketsPreserveEverySampleWithEightMsWritesAndContention() {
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
                // Simulate a blocking transaction every second. No block is
                // taken until the gate is available; schedule does not add
                // send duration to each period.
                val mod = now % 1_000_000_000L
                if(mod < 20_000_000L) {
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
            assertTrue(now < 100_150_000_000L)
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
