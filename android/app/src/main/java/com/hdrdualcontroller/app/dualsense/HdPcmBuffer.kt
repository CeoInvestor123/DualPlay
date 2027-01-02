// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

/** Stereo frames, not individual channel values. All operations are under the streamer's lock. */
internal class HdPcmBuffer(private val capacity: Int = MAX_QUEUE_FRAMES) {
    private val samples = ByteArray(capacity * 2)
    private val arrival = LongArray(capacity)
    private val sampleIds = LongArray(capacity)
    private var head = 0
    var size = 0
        private set
    var lastArrivalNs = 0L
        private set
    var overflow = 0L
        private set

    fun add(left: Byte, right: Byte, receivedNs: Long, sampleId: Long = -1) {
        if (size == capacity) {
            head = (head + 1) % capacity
            size--
            overflow++
        }
        val tail = (head + size) % capacity
        samples[tail * 2] = left
        samples[tail * 2 + 1] = right
        arrival[tail] = receivedNs
        sampleIds[tail] = sampleId
        lastArrivalNs = receivedNs
        size++
    }

    fun ready(now: Long, block: Int, starting: Boolean): Boolean {
        if (size == 0) return false
        // Prefill ~20 ms instead of two 0x39 reports (42.7 ms). A short
        // delivery gap never authorizes padding an active waveform.
        return size >= (if (starting) prefillFrames(block) else block) ||
            now - lastArrivalNs >= END_GAP_NS
    }

    fun take(out: ByteArray, times: LongArray, ids: LongArray? = null): Int {
        out.fill(0)
        val n = minOf(size, out.size / 2)
        for (i in 0 until n) {
            val index = (head + i) % capacity
            out[i * 2] = samples[index * 2]
            out[i * 2 + 1] = samples[index * 2 + 1]
            times[i] = arrival[index]
            ids?.set(i, sampleIds[index])
        }
        head = (head + n) % capacity
        size -= n
        return n
    }

    /** Do not replay a stale pulse after a stalled/disconnected HID transport. */
    fun discardExpired(now: Long, maxAgeNs: Long): Int {
        var dropped = 0
        while(size > 0 && now - arrival[head] > maxAgeNs) {
            head = (head + 1) % capacity
            size--; dropped++
        }
        return dropped
    }

    fun clear(): Int = size.also { size = 0; head = 0 }

    companion object {
        const val END_GAP_NS = 60_000_000L
        const val MAX_QUEUE_FRAMES = 120 // 40 ms hard cap
        fun prefillFrames(block: Int) = maxOf(60, block)

        /** Enhancement is gain only; one stereo scale preserves shape and balance. */
        fun frameGain(pcm: ByteArray, strength: Float, enhancement: Float): Float {
            return strength.coerceAtLeast(0f) * (1f + enhancement.coerceIn(0f, 1f) * 0.5f)
        }

        /** Symmetric nearest-integer rounding and clipping. */
        fun quantize(sample: Int, gain: Float): Int {
            if (sample == 0) return 0
            val raw = kotlin.math.abs(sample) * gain / 256f
            val limited = if(gain > 1f && raw > 96f) 96f + 31f * (raw - 96f) / (31f + raw - 96f) else raw
            val magnitude = (limited + 0.5f).toInt().coerceIn(0, 127)
            return if (sample < 0) -magnitude else magnitude
        }
    }
}

/** Bounded session histogram; p95 is the upper millisecond bucket, max/mean are exact. */
internal class HapticLatency {
    private val buckets = LongArray(1001)
    private var count = 0L
    private var sum = 0L
    private var max = 0L
    fun record(ns: Long) {
        val us = (ns.coerceAtLeast(0L) / 1000)
        count++; sum += us; max = maxOf(max, us)
        buckets[((us + 999) / 1000).coerceAtMost(1000).toInt()]++
    }
    fun p99Us(): String {
        if(count == 0L) return "n/a"
        val rank = count - count / 100
        var seen = 0L
        val i = buckets.indices.first { seen += buckets[it]; seen >= rank }
        return if(i == 1000) ">=999000" else (i * 1000).toString()
    }
    fun summary(): String {
        if (count == 0L) return "samples=0 avg_us=n/a p95_us=n/a max_us=n/a"
        val rank = count - count / 20
        var seen = 0L
        val p95 = buckets.indices.first { seen += buckets[it]; seen >= rank }
        return "samples=$count avg_us=${sum / count} p95_us=${if (p95 == 1000) ">=999000" else (p95 * 1000).toString()} max_us=$max"
    }
}
