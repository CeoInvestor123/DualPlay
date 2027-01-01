// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

import kotlin.math.sqrt

/** Feed only genuine input samples from one controller and one input source. */
internal class ControllerTimingWindow {
    data class Snapshot(
        val samples: Int,
        val rateHz: Double?,
        val maxIntervalMs: Double?,
        val jitterMs: Double?,
        val idleGaps: Int = 0,
        val activeRateHz: Double? = null,
        val activeMaxIntervalMs: Double? = null,
        val activeJitterMs: Double? = null,
        val lastSampleNs: Long? = null
    )
    private val times = java.util.ArrayDeque<Long>()
    private val windowNs = 5_000_000_000L

    @Synchronized fun reset() = times.clear()

    @Synchronized fun record(timestampNs: Long) {
        val last = times.peekLast()
        if (last != null && timestampNs <= last) return
        times.addLast(timestampNs)
        trim(timestampNs)
        while (times.size > 10000) times.removeFirst()
    }

    private fun trim(nowNs: Long) {
        while (times.isNotEmpty() && nowNs - times.peekFirst() > windowNs) times.removeFirst()
    }

    @Synchronized fun snapshot(nowNs: Long): Snapshot {
        trim(nowNs)
        if (times.size < 2) return Snapshot(times.size, null, null, null, lastSampleNs = times.peekLast())
        val gaps = times.toList().zipWithNext { a, b -> (b - a) / 1_000_000.0 }
        val mean = gaps.average()
        val jitter = sqrt(gaps.map { (it - mean) * (it - mean) }.average())
        // Idle gaps are real Android silence while sticks are still. Keep them in the
        // window metrics, and also report active-motion figures that skip those gaps.
        val active = gaps.filter { it <= IDLE_GAP_MS }
        val idleGaps = gaps.size - active.size
        val activeMean = active.takeIf { it.isNotEmpty() }?.average()
        val activeJitter = activeMean?.let { meanActive ->
            sqrt(active.map { (it - meanActive) * (it - meanActive) }.average())
        }
        return Snapshot(
            samples = times.size,
            rateHz = 1000.0 / mean,
            maxIntervalMs = gaps.maxOrNull(),
            jitterMs = jitter,
            idleGaps = idleGaps,
            activeRateHz = activeMean?.let { 1000.0 / it },
            activeMaxIntervalMs = active.maxOrNull(),
            activeJitterMs = activeJitter,
            lastSampleNs = times.peekLast()
        )
    }

    companion object {
        const val IDLE_GAP_MS = 250.0
    }
}

/** Shared Android event timing, scoped to the active input device by the event producer. */
internal val liveControllerTiming = ControllerTimingWindow()

/** Counts successful JNI state submissions, not network packets or raw controller reports. */
internal object ControllerSubmissionRate {
    private val timestamps = java.util.ArrayDeque<Long>()
    @Synchronized fun record(nowMs: Long) {
        timestamps.addLast(nowMs)
        trim(nowMs)
        while(timestamps.size > 20000) timestamps.removeFirst()
    }
    private fun trim(nowMs: Long) {
        while(timestamps.isNotEmpty() && nowMs - timestamps.peekFirst() >= 5000L) timestamps.removeFirst()
    }
    @Synchronized fun perSecond(nowMs: Long): Double {
        trim(nowMs)
        return timestamps.size / 5.0
    }
    @Synchronized fun reset() = timestamps.clear()
}

/** Measures synchronous dispatch-to-JNI completion only; never estimates network latency. */
internal object ControllerDispatchLatency {
    private val sourceUptime = ThreadLocal<Long>()
    fun sourceEventMs(): Long? = sourceUptime.get()
    fun <T> withSourceEvent(eventMs: Long?, block: () -> T): T {
        val previous = sourceUptime.get()
        if(eventMs == null) sourceUptime.remove() else sourceUptime.set(eventMs)
        try { return block() } finally {
            if(previous == null) sourceUptime.remove() else sourceUptime.set(previous)
        }
    }
    // Android event timestamps use uptime; pass a duration rather than mixing
    // uptime and the native monotonic clock's epoch.
    fun sourceAgeUs(): Long {
        val event = sourceEventMs() ?: return -1
        val age = android.os.SystemClock.uptimeMillis() - event
        return if(event > 0 && age in 0L..1000L) age * 1000L else -1
    }
    private data class Dispatch(val startNs: Long, var recorded: Boolean = false)
    private val dispatchStart = ThreadLocal<Dispatch>()
    private val samples = DispatchLatencySamples()
    fun <T> observe(block: () -> T): T {
        return observeFrom(android.os.SystemClock.elapsedRealtimeNanos(), block)
    }
    fun <T> observeFrom(startNs: Long, block: () -> T): T {
        val previous = dispatchStart.get()
        dispatchStart.set(Dispatch(startNs))
        try { return block() } finally {
            if(previous == null) dispatchStart.remove() else dispatchStart.set(previous)
        }
    }
    @Synchronized fun submitted() {
        val dispatch = dispatchStart.get() ?: return
        if(dispatch.recorded) return
        dispatch.recorded = true
        val now = android.os.SystemClock.elapsedRealtimeNanos()
        samples.record(now, (now - dispatch.startNs).coerceAtLeast(0L))
    }
    @Synchronized fun averageMs(): Double? = samples.averageMs(android.os.SystemClock.elapsedRealtimeNanos())
    @Synchronized fun reset() = samples.clear()
}

/** Successful HID GET_REPORT responses; not interrupt endpoint or physical report frequency. */
internal val liveHidResponseTiming = ControllerTimingWindow()

/** Fixed-size primitive ring; no pair/boxing allocation per submission or
 * full scan while diagnostics holds the same lock as the input path. */
internal class DispatchLatencySamples(private val capacity: Int = 10000) {
    init { require(capacity > 0) }
    private val times = LongArray(capacity)
    private val latencies = LongArray(capacity)
    private var head = 0
    private var size = 0
    private var sumNs = 0.0
    private fun remove() {
        sumNs -= latencies[head]
        head = (head + 1) % capacity
        size--
        if(size == 0) sumNs = 0.0
    }
    private fun trim(now: Long) {
        while(size > 0 && now - times[head] >= 5_000_000_000L) remove()
    }
    fun record(now: Long, latencyNs: Long) {
        trim(now)
        if(size == capacity) remove()
        val tail = (head + size) % capacity
        times[tail] = now
        latencies[tail] = latencyNs
        sumNs += latencyNs
        size++
    }
    fun averageMs(now: Long): Double? {
        trim(now)
        return if(size == 0) null else sumNs / size / 1_000_000.0
    }
    fun clear() { head = 0; size = 0; sumNs = 0.0 }
}
