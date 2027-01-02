package com.hdrdualcontroller.app.session

/** Event-driven processing ceiling, not raw HID or console network polling. */
internal object ControllerProcessingPolicy {
    fun ceiling(requested: Int, thermal: Int, costMs: Double, backoff: Boolean): Int {
        val target = if (requested == 0) { if(thermal == 0 && costMs < 0.65 && !backoff) 1000 else 500 } else requested.coerceIn(125, 1000)
        val cap = when {
            thermal >= 3 || costMs >= 3.0 -> 125 // Android THERMAL_STATUS_SEVERE
            thermal >= 2 || costMs >= 1.0 || backoff -> 250
            thermal == 1 || costMs >= 0.65 -> 500
            else -> 1000
        }
        return minOf(target, cap)
    }
    // Local Auto delivers a fresh real sample immediately only while healthy.
    // Explicit rate limits, thermal/load safeguards and recovery still apply.
    fun immediateLocal(local: Boolean, requested: Int, thermal: Int, costMs: Double,
        backoff: Boolean, recovering: Boolean): Boolean =
        local && requested == 0 && thermal == 0 && costMs < 0.65 && !backoff && !recovering

    // Android event batching is independent of the app submission ceiling. Even a 125 Hz
    // ceiling should receive fresh events immediately. Recovery limits submission, not Android delivery.
    @Suppress("UNUSED_PARAMETER")
    fun unbufferedAllowed(thermal: Int, recovering: Boolean): Boolean = thermal < 3

    // Handler delays include the deliberate rate limit. Only excess wait is worker lag.
    fun workerLate(waitNs: Long, scheduledMs: Long): Boolean =
        waitNs - scheduledMs * 1_000_000L > 8_000_000L

    fun pendingDue(nowNs: Long, scheduledNs: Long, delayMs: Long): Boolean =
        nowNs >= scheduledNs && nowNs - scheduledNs >= delayMs * 1_000_000L

    fun historyStart(size: Int): Int = (size - 32).coerceAtLeast(0)
    fun recentHistory(sampleMs: Long, eventMs: Long, nowMs: Long): Boolean =
        sampleMs < eventMs && nowMs - sampleMs in 0L..48L
}
