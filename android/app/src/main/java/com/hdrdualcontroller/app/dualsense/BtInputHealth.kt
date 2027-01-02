package com.hdrdualcontroller.app.dualsense

/** Never infer dead input from a quiet controller unless a continuous source
 * was actually observed. Raw HID is preferred; sensor reports and joystick
 * traffic are separately identified in diagnostics. */
internal object BtInputHealth {
    data class Snapshot(val raw: Long, val sensor: Long, val motion: Long, val activeMotion: Boolean, val key: Long)
    @Volatile private var raw = 0L
    @Volatile private var sensor = 0L
    @Volatile private var motion = 0L
    @Volatile private var activeMotion = false
    @Volatile private var key = 0L
    @Volatile private var write = 0L
    @Volatile private var writeDuration = 0L
    fun noteRaw(now: Long = System.nanoTime()) { raw = now }
    fun noteSensor(now: Long = System.nanoTime()) { sensor = now }
    fun noteMotion(active: Boolean, now: Long = System.nanoTime()) { activeMotion = active; motion = now }
    fun noteKey(now: Long = System.nanoTime()) { key = now }
    fun noteWrite(now: Long, duration: Long) { writeDuration = duration; write = now }
    fun snapshot() = Snapshot(raw, sensor, motion, activeMotion, key)
    fun reset() { raw = 0; sensor = 0; motion = 0; activeMotion = false; key = 0; write = 0; writeDuration = 0 }
    fun diagnostics(now: Long = System.nanoTime()): String {
        fun age(t: Long) = if(t == 0L) "n/a" else ((now-t)/1_000_000).toString()
        return "raw_age_ms=" + age(raw) + " sensor_age_ms=" + age(sensor) + " motion_age_ms=" + age(motion) +
            " key_age_ms=" + age(key) + " bt_write_age_ms=" + age(write) + " bt_write_ms=" + writeDuration/1_000_000.0
    }
}

internal class BtHapticWatchdog {
    private var pausedAt = 0L
    private var armed = false
    fun update(now: Long, input: BtInputHealth.Snapshot, outputActive: Boolean): Int {
        val latest = maxOf(input.raw, input.sensor, input.motion, input.key)
        val expect = input.raw != 0L || input.sensor != 0L || input.activeMotion
        val heartbeat = if(expect) latest else 0L
        if(pausedAt != 0L) {
            if(latest > pausedAt) { pausedAt = 0L; armed = false; return 1 }
            return 0
        }
        if(!expect) armed = false
        if(heartbeat != 0L && now - heartbeat <= 500_000_000L) armed = true
        if(outputActive && armed && heartbeat != 0L && now - heartbeat > 500_000_000L) {
            pausedAt = now
            return -1
        }
        return 0
    }
}
