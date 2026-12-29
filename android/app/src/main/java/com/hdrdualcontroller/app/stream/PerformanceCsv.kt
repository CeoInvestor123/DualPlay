package com.hdrdualcontroller.app.stream

import java.util.Locale

/** Numeric-only export. Radio code: 0 unknown, 1 Wi-Fi, 2 unidentified cellular, 3 LTE, 4 NSA, 5 NR, 6 Ethernet. */
object PerformanceCsv {
    const val prefix = "PerfCSV: "
    const val header = "elapsed_ms,received_kbps,packet_loss_pct,ack_rtt_ms,decoder_fps,surface_release_fps,decode_avg_ms,decode_p95_ms,decoder_input_to_surface_last_window_max_ms,release_gap_last_window_max_ms,release_last_window_slowest_1pct_fps,network_lost_frames_total,recovery_skips_total,decoder_rejects_total,late_render_drops_total,release_stutter_gaps_total,release_failures_total,console_target_kbps,audio_queue_ms,network_type_code,handover_generation,handover_settling,advisory_kbps,controller_android_sample_hz,controller_max_interval_ms,controller_jitter_ms,controller_samples,controller_jni_submissions_per_s,controller_dispatch_to_jni_ms,app_background"
    private val columns = header.split(',').size
    private val number = Regex("-?[0-9]+(?:\\.[0-9]+)?")
    fun row(elapsedMs: Long, rates: StreamRates, releaseFps: Double?, raw: LongArray, networkLost: Long, radioCode: Int = 0, generation: Int = 0, settling: Boolean = false, advisoryKbps: Int? = null, controllerFields: List<Double?> = List(6) { null }, background: Boolean = false): String {
        fun n(v: Double?) = v?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.3f", it) } ?: ""
        fun count(i: Int) = raw.getOrNull(i)?.toString() ?: ""
        fun positive(i: Int, divisor: Double) = n(raw.getOrNull(i)?.takeIf { it > 0 }?.div(divisor))
        return listOf(elapsedMs.toString(), n(rates.bitrateKbps), n(rates.lossPercent), n(rates.rttMs),
            n(rates.decodedFps), n(releaseFps), positive(13, 1000.0), positive(14, 1000.0),
            positive(31, 1000.0), positive(29, 1000.0), positive(30, 1000.0),
            networkLost.toString(), count(20), count(21), count(22), count(28), count(32),
            positive(16, 1.0), n(raw.getOrNull(15)?.div(10.0)), radioCode.toString(), generation.toString(), if(settling) "1" else "0", advisoryKbps?.toString() ?: "").plus(List(6) { n(controllerFields.getOrNull(it)) }).plus(if(background) "1" else "0").joinToString(",")
    }
    fun extract(lines: Sequence<String>): Sequence<String> = lines.mapNotNull { line ->
        val row = line.substringAfter(prefix, "")
        val fields = row.split(',')
        if(fields.first().matches(number) && fields.all { it.isEmpty() || it.matches(number) }) {
            when(fields.size) {
                columns -> row
                19, 23, 29 -> row + ",".repeat(columns - fields.size) // preserve older exports with unavailable new fields
                else -> null
            }
        } else null
    }
}
