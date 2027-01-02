// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent

/** Activity dispatch is the sole measurement entry point. */
internal object AndroidInputRateDiagnostics {
    val stream = AndroidInputRateWindow()
    val sensors = ControllerSensorDeliveryWindow()
    private val emptyHistory = LongArray(0)
    private val test = AndroidInputRateWindow()
    @Volatile private var deadlineMs = 0L
    fun testing() = deadlineMs != 0L
    fun startTest() {
        val now = SystemClock.uptimeMillis()
        test.reset(now); deadlineMs = now + 10_000
    }
    fun endTest(): AndroidInputRateWindow.Result {
        val now = SystemClock.uptimeMillis()
        val end = deadlineMs.takeIf { it > 0 }?.let { minOf(now, it) } ?: now
        deadlineMs = 0
        return test.result(end)
    }
    fun cancelTest() { deadlineMs = 0 }
    fun record(event: MotionEvent, streaming: Boolean) {
        if(!ControllerMotionTiming.isDualSenseMotion(event)) return
        val now = SystemClock.uptimeMillis()
        val current = if(Build.VERSION.SDK_INT >= 34) event.eventTimeNanos else event.eventTime * 1_000_000L
        val history = if(event.historySize == 0) emptyHistory else LongArray(event.historySize) { i ->
            if(Build.VERSION.SDK_INT >= 34) event.getHistoricalEventTimeNanos(i) else event.getHistoricalEventTime(i) * 1_000_000L
        }
        if(testing()) {
            if(now <= deadlineMs) test.record(now, event.deviceId, current, history)
        }
        else if(streaming) stream.record(now, event.deviceId, current, history)
    }
}

/** Timestamp-deduplicated controller sensor events over the same measured elapsed window. */
internal class ControllerSensorDeliveryWindow {
    private var started = -1L
    private var gyro = 0; private var accel = 0
    private var gyroStamp = Long.MIN_VALUE; private var accelStamp = Long.MIN_VALUE
    @Synchronized fun reset(now: Long) {
        started = now; gyro = 0; accel = 0; gyroStamp = Long.MIN_VALUE; accelStamp = Long.MIN_VALUE
    }
    @Synchronized fun record(gyroscope: Boolean, stamp: Long) {
        if(started < 0 || stamp <= 0) return
        if(gyroscope && stamp > gyroStamp) { gyroStamp = stamp; gyro++ }
        else if(!gyroscope && stamp > accelStamp) { accelStamp = stamp; accel++ }
    }
    @Synchronized fun drain(now: Long): String {
        val duration = now - started
        fun hz(n: Int) = if(started < 0 || duration <= 0 || n == 0) "unavailable" else
            String.format(java.util.Locale.US, "%.1f", n * 1000.0 / duration)
        val result = "Android controller gyro delivered Hz=" + hz(gyro) + ", accel delivered Hz=" + hz(accel) + ", sensor window ms=" + duration
        started = now; gyro = 0; accel = 0
        return result
    }
}
