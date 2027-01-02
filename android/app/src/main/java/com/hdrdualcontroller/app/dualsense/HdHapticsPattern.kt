package com.hdrdualcontroller.app.dualsense

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

internal object HdHapticsPattern {
    private val running = AtomicBoolean(false)
    // 10 ms alternating high-frequency pulses at 10 Hz; alternating stereo side.
    fun frame(index: Int): ByteArray = ByteArray(120).also { out ->
        if(index % 10 == 0) {
            val channel = (index / 10) % 2
            repeat(30) { i ->
                val sample = if(i % 6 < 3) 24000 else -24000
                out[i*4+channel*2] = sample.toByte()
                out[i*4+channel*2+1] = (sample shr 8).toByte()
            }
        }
    }

    fun run(context: Context, smallPackets: Boolean, buffer: Int, done: (Boolean) -> Unit) {
        if(!running.compareAndSet(false, true)) { done(false); return }
        Thread({
            val sender = DualSenseBluetoothSender(context.applicationContext)
            var streamer: HdHapticsStreamer? = null
            var ok = false
            try {
                if(sender.open() && sender.connectedController() != null) {
                    val totals = HdHapticsSessionTotals()
                    val player = HdHapticsStreamer(sender, sender::nextSequence, 1f, buffer, smallPackets, stats = totals)
                    streamer = player
                    val start = System.nanoTime()
                    repeat(200) { index ->
                        val due = start + index * 10_000_000L
                        while(System.nanoTime() < due) LockSupport.parkNanos(due-System.nanoTime())
                        player.onFrame(frame(index))
                    }
                    // Allow the final partial block to drain at a true end gap.
                    Thread.sleep(150)
                    player.close()
                    streamer = null
                    ok = totals.samplesSent == 6000L && totals.failed == 0L
                }
            } catch (_: Exception) {
                ok = false
            } finally {
                streamer?.close()
                sender.close()
                running.set(false)
                Handler(Looper.getMainLooper()).post { done(ok) }
            }
        }, "DualSensePattern").start()
    }
}
