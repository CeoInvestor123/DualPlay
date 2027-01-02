package com.hdrdualcontroller.app.dualsense

import kotlin.math.abs
import kotlin.math.sqrt

/** Whole-session bounded per-second statistics. */
internal class HdPcmTrace {
    private var started = 0L
    private var inputPeak = 0; private var outputPeak = 0
    private var inputSq = 0.0; private var outputSq = 0.0
    private var inputCount = 0L; private var outputCount = 0L
    private var erased = 0L; private var reports = 0L; private var failed = 0L
    private var appliedGain = 1f; private var limited = 0L; private var gated = 0L
    private var idleSq = 0.0; private var idleN = 0L; private var replay = 0L
    private var silentInputs = 0L
    private val flags = linkedMapOf<String, Int>()
    private val inputSpectrum = HdBandEnergy()
    private val outputSpectrum = HdBandEnergy()
    @Synchronized fun receive(pcm: ByteArray, id: Long, now: Long) {
        if(started == 0L) started = now
        for(i in pcm.indices step 4) {
            fun sample(offset: Int) = (pcm[offset+1].toInt() shl 8) or (pcm[offset].toInt() and 255)
            inputSpectrum.add(sample(i) / 32768.0, sample(i+2) / 32768.0)
        }
        for(i in pcm.indices step 2) {
            val x = (pcm[i+1].toInt() shl 8) or (pcm[i].toInt() and 255)
            inputPeak = maxOf(inputPeak, abs(x)); inputSq += x.toDouble() * x; inputCount++
        }
    }
    @Synchronized fun converted(input: Int, output: Int, gain: Float, limiter: Boolean, gate: Boolean) {
        appliedGain = gain; if(limiter) limited++; if(gate && input != 0) gated++; if(input == 0) silentInputs++
        if(input != 0 && output == 0) erased++
    }
    @Synchronized fun sent(report: ByteArray, ids: LongArray, taken: Int, now: Long, ok: Boolean, underrunSilence: Boolean = false) {
        val single = (report[0].toInt() and 255) == OutputReportBuilder.REPORT_ID_HAPTICS_SINGLE
        val compactDouble = single && report[3].toInt() == 4
        val offset = if(compactDouble) 10 else if(single) 13 else 12
        val size = if(single && !compactDouble) 64 else 128
        val key = "id=0x" + (report[0].toInt() and 255).toString(16) +
            "/audioControl=0x" + (report[4].toInt() and 255).toString(16) + "/motorFlags=not-in-PCM-report"
        flags[key] = (flags[key] ?: 0) + 1
        reports++
        if(!ok) { failed++; return }
        for(i in offset until offset+size step 2) outputSpectrum.add(report[i].toInt() / 128.0, report[i+1].toInt() / 128.0)
        for(i in offset until offset+size) {
            val x = report[i].toInt()
            outputPeak = maxOf(outputPeak, abs(x)); outputSq += x.toDouble()*x; outputCount++
            if(underrunSilence) { idleSq += x.toDouble()*x; idleN++; if(x != 0) replay++ }
        }
    }
    fun emit(now: Long, log: ((String) -> Unit)?, force: Boolean = false) {
        val line = synchronized(this) { drain(now, force) }
        if(line != null) log?.invoke(line)
    }
    private fun drain(now: Long, force: Boolean): String? {
        if(started == 0L || (!force && now-started < 1_000_000_000L)) return null
        val line = if(inputCount != 0L || reports != 0L) ("HD_PCM interval_ms=" + (now-started)/1000000 + " input_peak=$inputPeak input_rms=" + sqrt(inputSq / maxOf(1L,inputCount)) + " input_n=$inputCount output_peak=$outputPeak output_rms=" + sqrt(outputSq / maxOf(1L,outputCount)) + " output_n=$outputCount nonzero_to_zero=$erased gain=$appliedGain limiter_hits=$limited gate_zeroed=$gated silent_input_samples=$silentInputs underrun_replay_samples=$replay idle_output_rms=" + (if(idleN > 0) sqrt(idleSq/idleN).toString() else "n/a") + " idle_output_n=$idleN reports=$reports failed=$failed spectrum_input=" + inputSpectrum.summary() + " spectrum_output=" + outputSpectrum.summary() + " actual_headers=" + flags.entries.joinToString(";") { it.key + "=" + it.value } ) else null
        inputSpectrum.reset(); outputSpectrum.reset()
        started = now; inputPeak=0; outputPeak=0; inputSq=0.0; outputSq=0.0
        inputCount=0; outputCount=0; erased=0; reports=0; failed=0; flags.clear(); limited=0; gated=0; idleSq=0.0; idleN=0; replay=0; silentInputs=0
        return line
    }
    fun flush(log: ((String) -> Unit)?) = emit(System.nanoTime(), log, true)
}
