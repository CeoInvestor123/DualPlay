package com.hdrdualcontroller.app.dualsense

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** One outstanding HID request across monitor instances; optional HD output yields to input. */
internal object HidTransportGate {
    private val lock = ReentrantLock(true)
    fun beginRead(): Boolean = try {
        lock.tryLock(20L, TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
    fun tryOutput(): Boolean = try {
        lock.tryLock(0L, TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
    fun end() = lock.unlock()
}
