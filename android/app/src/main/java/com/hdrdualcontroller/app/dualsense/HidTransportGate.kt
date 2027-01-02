package com.hdrdualcontroller.app.dualsense

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** One outstanding HID request across monitor instances; reads and writes serialize only command submission. */
internal object HidTransportGate {
    private val lock = ReentrantLock(true)
    private val reportPending = java.util.concurrent.atomic.AtomicBoolean()
    private val streamReaders = java.util.concurrent.atomic.AtomicInteger()
    fun streamStarted() { streamReaders.incrementAndGet() }
    val gameplayActive get() = streamReaders.get() > 0
    fun streamStopped() { streamReaders.decrementAndGet() }
    fun beginStatusRead(): Boolean {
        if (streamReaders.get() > 0 || !tryOutput()) return false
        if (streamReaders.get() == 0) return true
        end()
        return false
    }
    // Only the Binder submission is serialized with output. The response arrives
    // on a broadcast receiver; retaining this reservation (not the transport lock)
    // prevents overlapping GET_REPORTs across monitor instances.
    fun beginReportRequest(statusOnly: Boolean): Boolean {
        if (!reportPending.compareAndSet(false, true)) return false
        val acquired = beginStatusRead() // every GET_REPORT yields during gameplay
        if (!acquired) reportPending.set(false)
        return acquired
    }
    fun finishReportRequest() { reportPending.set(false) }

    fun beginRead(): Boolean = try {
        lock.tryLock(0L, TimeUnit.MILLISECONDS)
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
