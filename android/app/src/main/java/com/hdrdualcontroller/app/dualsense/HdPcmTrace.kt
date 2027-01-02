package com.hdrdualcontroller.app.dualsense

import kotlin.math.abs
import kotlin.math.sqrt

/** Bounded capture. Store bytes on the real-time path; format only at session shutdown. */
internal class HdPcmTrace {
    private data class Rx(val id: Long, val at: Long, val pcm: ByteArray)
    private data class Tx(val at: Long, val ids: LongArray, val report: ByteArray, val taken: Int, val ok: Boolean)
    private val rx = ArrayList<Rx>()
    private val tx = ArrayList<Tx>()
    private var start = 0L
    private var endId = -1L
    @Synchronized fun receive(pcm: ByteArray, id: Long, now: Long) {
        if (start == 0L) start = now
        if (now - start >= 2_000_000_000L || rx.size >= 220) return
        val n = minOf(pcm.size / 4, (6000L - (id - (rx.firstOrNull()?.id ?: id))).coerceAtLeast(0L).toInt())
        if (n == 0) return
        rx.add(Rx(id, now, pcm.copyOf(n * 4)))
        endId = id + n
    }
    @Synchronized fun sent(report: ByteArray, ids: LongArray, taken: Int, now: Long, ok: Boolean) {
        if (endId < 0 || taken <= 0 || ids[0] >= endId || tx.size >= 220) return
        tx.add(Tx(now, ids.copyOf(taken), report.copyOf(), taken, ok))
    }
    private fun metrics(values: IntArray): String {
        if(values.isEmpty()) return "peak=0 rms=0"
        return "peak=${values.maxOf { abs(it) }} rms=${sqrt(values.sumOf { it.toDouble() * it } / values.size).toInt()}"
    }
    @Synchronized fun flush(log: ((String) -> Unit)?) {
        if(log == null || rx.isEmpty()) return
        val lines = ArrayList<String>()
        lines.add("HD_PCM_TRACE start stereo L,R; signed int16 input, signed int8 output; capture first 2s/6000 frames; sample ids zero-based")
        for (r in rx) {
            val v = IntArray(r.pcm.size / 2) { i -> (r.pcm[i*2+1].toInt() shl 8) or (r.pcm[i*2].toInt() and 255) }
            lines.add("HD_PCM_RX id=${r.id} us=${(r.at-start)/1000} ${metrics(v)} pcm16=${v.joinToString(",")}")
        }
        for (t in tx) {
            val single = (t.report[0].toInt() and 255) == OutputReportBuilder.REPORT_ID_HAPTICS_SINGLE
            val offset = if(single) 13 else 12
            val size = if(single) 64 else 128
            val v = IntArray(size) { t.report[offset+it].toInt() }
            val crc = t.report.takeLast(4).joinToString(",") { (it.toInt() and 255).toString() }
            val header = t.report.take(offset).joinToString(",") { (it.toInt() and 255).toString() }
            lines.add("HD_PCM_TX us=${(t.at-start)/1000} accepted=${t.ok} source_ids=${t.ids.joinToString(",")} padding=${size/2-t.taken} ${metrics(v)} header=$header crc=$crc pcm8=${v.joinToString(",")}")
        }
        lines.add("HD_PCM_TRACE end")
        log(lines.joinToString("\n"))
        rx.clear(); tx.clear()
    }
}
