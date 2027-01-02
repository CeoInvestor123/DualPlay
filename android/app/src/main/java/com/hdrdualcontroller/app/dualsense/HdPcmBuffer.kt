// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

/** Stereo frames, not individual channel values. All operations are under the streamer's lock. */
internal class HdPcmBuffer(private val capacity: Int = 512) {
    private val samples = ByteArray(capacity * 2)
    private val arrival = LongArray(capacity)
    private var head = 0
    var size = 0
        private set
    var lastArrivalNs = 0L
        private set
    var overflow = 0L
        private set

    fun add(left: Byte, right: Byte, receivedNs: Long) {
        if (size == capacity) {
            head = (head + 1) % capacity
            size--
            overflow++
        }
        val tail = (head + size) % capacity
        samples[tail * 2] = left
        samples[tail * 2 + 1] = right
        arrival[tail] = receivedNs
        lastArrivalNs = receivedNs
        size++
    }

    fun ready(now: Long, block: Int, starting: Boolean): Boolean {
        if (size == 0) return false
        // At 3 kHz a 30-frame source packet spans 10 ms. Prefill two
        // report blocks; only a genuine inter-effect gap permits a partial.
        return size >= (if (starting) block * 2 else block) ||
            now - lastArrivalNs >= END_GAP_NS
    }

    fun take(out: ByteArray, times: LongArray): Int {
        out.fill(0)
        val n = minOf(size, out.size / 2)
        for (i in 0 until n) {
            val index = (head + i) % capacity
            out[i * 2] = samples[index * 2]
            out[i * 2 + 1] = samples[index * 2 + 1]
            times[i] = arrival[index]
        }
        head = (head + n) % capacity
        size -= n
        return n
    }

    fun clear(): Int = size.also { size = 0; head = 0 }

    companion object {
        const val END_GAP_NS = 30_000_000L

        /** No rounding, compression, boost or asymmetric saturation at unity. */
        fun quantize(sample: Int, gain: Float): Int =
            if (gain == 1f) sample shr 8
            else (sample * gain / 256f).toInt().coerceIn(-128, 127)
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
    fun summary(): String {
        if (count == 0L) return "samples=0 avg_us=n/a p95_us=n/a max_us=n/a"
        val rank = count - count / 20
        var seen = 0L
        val p95 = buckets.indices.first { seen += buckets[it]; seen >= rank }
        return "samples=$count avg_us=${sum / count} p95_us=${if (p95 == 1000) ">=999000" else (p95 * 1000).toString()} max_us=$max"
    }
}
