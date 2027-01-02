package com.hdrdualcontroller.app.dualsense

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** One outstanding HID request across monitor instances; optional HD output yields to input. */
internal object HidTransportGate {
    private val lock = ReentrantLock(true)
    private val streamReaders = java.util.concurrent.atomic.AtomicInteger()
    fun streamStarted() { streamReaders.incrementAndGet() }
    fun streamStopped() { streamReaders.decrementAndGet() }
    fun beginStatusRead(): Boolean {
        if (streamReaders.get() > 0 || !tryOutput()) return false
        if (streamReaders.get() == 0) return true
        end()
        return false
    }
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
    // Output worker only: queue fairly for a short interval instead of perpetually losing
    // to consecutive GET_REPORT calls. No gameplay input thread waits on this method.
    fun tryFeedbackOutput(): Boolean = try {
        lock.tryLock(8L, TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }
    fun end() = lock.unlock()
}
