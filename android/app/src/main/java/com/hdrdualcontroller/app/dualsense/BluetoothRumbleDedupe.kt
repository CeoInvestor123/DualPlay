package com.hdrdualcontroller.app.dualsense

/** Output executor only. Keep periodic refresh; never drop a changed motor or a stop transition. */
internal class BluetoothRumbleDedupe {
    private var heavy: Int? = null
    private var light: Int? = null
    private var at = Long.MIN_VALUE
    fun reset() { heavy = null; light = null; at = Long.MIN_VALUE }
    fun duplicate(h: Int?, l: Int?, now: Long): Boolean =
        h != null && l != null && h == heavy && l == light && at != Long.MIN_VALUE && now >= at && now - at < (if(h == 0 && l == 0) 100L else 32L)
    fun record(h: Int?, l: Int?, now: Long) {
        if(h != null && l != null) { heavy = h; light = l; at = now }
    }
}

/** Pure scheduling policy: rate-limit motor reports, without delaying trigger-only reports. */
internal object BluetoothMotorCadence {
    const val INTERVAL_MS = 16L
    fun motorDue(now: Long, next: Long) = now >= next
    fun nextDeadline(now: Long) = now + INTERVAL_MS
    fun deferMotor(bluetooth: Boolean, hasMotor: Boolean, now: Long, next: Long) =
        bluetooth && hasMotor && !motorDue(now, next)
}
