// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

import kotlin.math.ceil

/** One Android device, counted at dispatch, never in the processing or HID polling loop. */
internal class AndroidInputRateWindow {
    data class Result(
        val durationMs: Long, val deliveries: Int, val historicalOffered: Int,
        val historicalUnique: Int, val samples: Int, val medianMs: Double?, val p99Ms: Double?,
        val deviceId: Int?, val deviceChanged: Boolean
    ) {
        fun format(): String {
            fun rate(count: Int) = if(deviceId == null || deviceChanged || durationMs <= 0) "unavailable"
                else String.format(java.util.Locale.US, "%.1f", count * 1000.0 / durationMs)
            fun ms(value: Double?) = value?.let { String.format(java.util.Locale.US, "%.3f", it) } ?: "unavailable"
            return "Android-delivered sample rate: MotionEvent deliveries/s=${rate(deliveries)}, " +
                "historical offered/s=${rate(historicalOffered)}, historical unique/s=${rate(historicalUnique)}, " +
                "combined unique samples/s=${rate(samples)}, sample interval median=${ms(medianMs)} ms, p99=${ms(p99Ms)} ms, " +
                "duration=${durationMs} ms, samples=$samples, deviceChanged=$deviceChanged"
        }
    }
    private var startMs = -1L
    private var device: Int? = null
    private var previousDevice: Int? = null
    private var changed = false
    private var lastDelivery = Long.MIN_VALUE
    private var lastSample = Long.MIN_VALUE
    private var deliveries = 0
    private var offered = 0
    private var historyUnique = 0
    private var samples = 0
    private val gaps = LongArray(20000)
    private var gapCount = 0

    @Synchronized fun reset(nowMs: Long) {
        startMs = nowMs; device = null; previousDevice = null; changed = false
        lastDelivery = Long.MIN_VALUE; lastSample = Long.MIN_VALUE
        deliveries = 0; offered = 0; historyUnique = 0; samples = 0; gapCount = 0
    }

    @Synchronized fun record(nowMs: Long, deviceId: Int, currentNs: Long, historical: LongArray) {
        if(startMs < 0) reset(nowMs)
        if(device == null) {
            device = deviceId
            if(previousDevice != deviceId) { lastDelivery = Long.MIN_VALUE; lastSample = Long.MIN_VALUE }
            previousDevice = deviceId
        }
        if(device != deviceId) { changed = true; return }
        if(currentNs <= lastDelivery) return
        lastDelivery = currentNs; deliveries++; offered += historical.size
        fun sample(ns: Long, old: Boolean) {
            if(ns <= 0 || ns <= lastSample || ns > currentNs) return
            if(samples > 0 && lastSample != Long.MIN_VALUE && gapCount < gaps.size) gaps[gapCount++] = ns - lastSample
            lastSample = ns; samples++; if(old) historyUnique++
        }
        historical.forEach { sample(it, true) }
        sample(currentNs, false)
    }

    @Synchronized fun result(nowMs: Long): Result {
        val sorted = gaps.copyOf(gapCount).apply { sort() }
        fun percentile(fraction: Double): Double? = if(sorted.isEmpty() || changed) null
            else sorted[(ceil(sorted.size * fraction).toInt() - 1).coerceIn(0, sorted.lastIndex)] / 1_000_000.0
        val middle = if(sorted.isEmpty() || changed) null else
            (sorted[(sorted.size - 1) / 2].toDouble() + sorted[sorted.size / 2]) / 2_000_000.0
        return Result(if(startMs < 0) 0 else (nowMs - startMs).coerceAtLeast(0), deliveries,
            offered, historyUnique, samples, middle, percentile(.99), device, changed)
    }

    @Synchronized fun drain(nowMs: Long): Result {
        val result = result(nowMs)
        // New window, retaining the same device's high-water marks.
        startMs = nowMs; device = null; changed = false
        deliveries = 0; offered = 0; historyUnique = 0; samples = 0; gapCount = 0
        return result
    }
}
