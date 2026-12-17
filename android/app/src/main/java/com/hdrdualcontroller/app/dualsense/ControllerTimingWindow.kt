// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

import kotlin.math.sqrt

/** Feed only genuine input samples from one controller and one input source. */
internal class ControllerTimingWindow {
    data class Snapshot(val samples: Int, val rateHz: Double?, val maxIntervalMs: Double?, val jitterMs: Double?)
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
        if (times.size < 2) return Snapshot(times.size, null, null, null)
        val gaps = times.toList().zipWithNext { a, b -> (b - a) / 1_000_000.0 }
        val mean = gaps.average()
        val jitter = sqrt(gaps.map { (it - mean) * (it - mean) }.average())
        return Snapshot(times.size, 1000.0 / mean, gaps.maxOrNull(), jitter)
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
