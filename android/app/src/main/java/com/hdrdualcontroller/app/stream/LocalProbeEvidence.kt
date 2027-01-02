// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.stream

/** Consecutive fresh, loaded seconds with no adverse counter changes. Missing evidence is not success. */
internal class LocalProbeEvidence {
    private var previousCounters: List<Long?>? = null
    private var lastAt = 0L
    private var runStart: Long? = null
    private var cleanSamples = 0
    private var bad = false
    val ready: Boolean get() = !bad && cleanSamples >= 60 &&
        (runStart?.let { lastAt - it >= 59_000L } == true)

    fun sample(at: Long, request: Int, received: Double?, freshRtt: Double?, loss: Double,
        lostFps: Double?, counters: List<Long?>, eligible: Boolean, rawPeakMs: Double?) {
        val old = previousCounters
        previousCounters = counters
        val gap = if(lastAt == 0L) 0L else at - lastAt
        lastAt = at
        val complete = counters.size == 6 && counters.all { it != null && it >= 0 } &&
            old != null && old.size == counters.size && old.all { it != null && it >= 0 }
        val counterChange = complete && old != counters
        val unhealthy = counterChange || loss >= 0.5 || (lostFps != null && lostFps > 0.0) ||
            (freshRtt != null && freshRtt > 5.0)
        // Raw ACK maximum can expose spikes between one-second polls. A single raw
        // outlier prevents a higher launch probe, but does not cut the current rate.
        if((eligible && unhealthy) || (rawPeakMs != null && rawPeakMs >= 12.0)) bad = true
        val clean = eligible && rawPeakMs != null && rawPeakMs.isFinite() && rawPeakMs >= 0.01 && rawPeakMs < 12.0 && complete && !unhealthy && gap in 500L..2000L &&
            received != null && received.isFinite() && received >= request * 0.70 &&
            freshRtt != null && freshRtt.isFinite() && freshRtt in 0.01..3.0 &&
            loss.isFinite() && loss >= 0.0 && loss < 0.5 && lostFps == 0.0
        if(!clean) {
            runStart = null
            cleanSamples = 0
        } else {
            if(runStart == null) runStart = at
            cleanSamples++
        }
    }
}
