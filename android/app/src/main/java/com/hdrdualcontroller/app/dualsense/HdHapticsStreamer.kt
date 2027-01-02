// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

import android.bluetooth.BluetoothDevice
import java.util.concurrent.locks.LockSupport

/** Shared across BT reattach attempts in one feedback session. */
internal class HdHapticsSessionTotals {
    val latency = HapticLatency()
    val writeLatency = HapticLatency()
    val trace = HdPcmTrace()
    var overflow = 0L
    var stale = 0L
    var frames = 0L
    var received = 0L
    var silentFrames = 0L
    var idleSilenceSkipped = 0L
    var malformedFrames = 0L
    var suppressed = 0L
    var suppressedMute = 0L
    var suppressedRecovery = 0L
    var muteDropped = 0L
    var recoveryDropped = 0L
    var closeDropped = 0L
    var transportDropped = 0L
    var reports = 0L
    var failed = 0L
    var stateFailed = 0L
    var samplesSent = 0L
    var padded = 0L
    var partial = 0L
    var clipped = 0L
    var gateDeferrals = 0L
    var underruns = 0L
    var peakQueue = 0
}

/**
 * PS5 3 kHz stereo PCM -> DualSense BT audio-haptics. Protocol research:
 * SAxense (https://github.com/egormanga/SAxense, https://apps.sdore.me/)
 * and https://iamkaf.github.io/ds5-native/protocol.html.
 * Producer never waits for Bluetooth; a single paced consumer owns PCM.
 */
class HdHapticsStreamer internal constructor(
    private val sender: DualSenseBluetoothSender,
    private val nextSequence: () -> Int,
    private val gain: Float = 1f,
    private val controllerBuffer: Int = OutputReportBuilder.HAPTICS_BUFFER_LENGTH,
    private val singleBlock: Boolean = true,
    private val enhancement: Float = 0f,
    private val stats: HdHapticsSessionTotals = HdHapticsSessionTotals(),
    private val log: ((String) -> Unit)? = null
) {
    private val blockSamples = if (singleBlock) 32 else 64
    private val periodNs = blockSamples * 1_000_000_000L / OutputReportBuilder.HAPTICS_SAMPLE_RATE
    private val lock = stats
    private val buffer = HdPcmBuffer()
    @Volatile private var running = true
    @Volatile private var menuMuted = false
    @Volatile private var isolatedUntilNs = 0L
    @Volatile private var modeGeneration = 0
    @Volatile var motorMode = false
        private set
    @Volatile private var lastRealFrameNs = 0L
    @Volatile private var lastNonzeroNs = 0L
    @Volatile private var inFlight = false
    @Volatile private var inputPaused = false
    private val inputWatchdog = BtHapticWatchdog()
    @Volatile var gainScale = 1f
    private val thread = Thread(::run, "DualSenseHaptics").also { it.isDaemon = true; it.start() }

    private fun blocked(now: Long) = menuMuted || now < isolatedUntilNs

    /** PCM wins over classic rumble while queued, in flight or within the end-of-effect gap. */
    fun hasRecentPcm(): Boolean = synchronized(lock) {
        !blocked(System.nanoTime()) && (inFlight || buffer.size > 0 ||
            (lastRealFrameNs != 0L && System.nanoTime() - lastRealFrameNs < HdPcmBuffer.END_GAP_NS))
    }

    /** A genuine motor report changed firmware mode; re-enter audio mode before the next PCM block. */
    fun setClassicRumbleActive(active: Boolean) {
        motorMode = active
        if (active) modeGeneration++
        LockSupport.unpark(thread)
    }

    fun onFrame(pcm: ByteArray, receivedNs: Long = System.nanoTime()) {
        synchronized(lock) {
            stats.frames++
            if (pcm.isEmpty() || pcm.size % 4 != 0) { stats.malformedFrames++; return }
            val n = pcm.size / 4
            stats.received += n
            val firstId = stats.received - n
            stats.trace.receive(pcm, firstId, receivedNs)
            if (pcm.all { it == 0.toByte() }) stats.silentFrames++ else lastNonzeroNs = receivedNs
            val now = System.nanoTime()
            if (!running) { stats.closeDropped += n; return }
            if (blocked(now) || inputPaused) {
                stats.suppressed += n
                if(menuMuted) stats.suppressedMute += n else stats.suppressedRecovery += n
                return
            }
            lastRealFrameNs = now
            val scale = HdPcmBuffer.frameGain(pcm, gain * gainScale, enhancement)
            val overflowBefore = buffer.overflow
            for (i in pcm.indices step 4) {
                buffer.add(convert(pcm[i], pcm[i + 1], scale), convert(pcm[i + 2], pcm[i + 3], scale), receivedNs, firstId + i / 4)
            }
            stats.overflow += buffer.overflow - overflowBefore
            stats.peakQueue = maxOf(stats.peakQueue, buffer.size)
        }
        LockSupport.unpark(thread)
    }

    private fun convert(lo: Byte, hi: Byte, scale: Float): Byte {
        val sample = (hi.toInt() shl 8) or (lo.toInt() and 255)
        // Natural mode is a direct signed PCM16 -> PCM8 conversion, with no DC
        // filter, synthetic waveforms, channel swap or resampling.
        val clean = sample
        val scaled = clean * scale
        // Floating point roundoff at the signed endpoints is not clipping.
        if (scale <= 1f && (scaled < -32768.01f || scaled > 32767.01f)) stats.clipped++
        val output = HdPcmBuffer.quantize(clean, scale)
        stats.trace.converted(sample, output, scale, scale > 1f && kotlin.math.abs(clean) * scale / 256f > 96f, sample == 0)
        return output.toByte()
    }

    fun setMenuMuted(muted: Boolean) {
        synchronized(lock) {
            menuMuted = muted
            if (muted) { stats.muteDropped += buffer.clear(); lastRealFrameNs = 0L }
        }
        LockSupport.unpark(thread)
    }

    fun discardBufferedFrames() {
        synchronized(lock) {
            isolatedUntilNs = System.nanoTime() + 2_500_000_000L
            stats.recoveryDropped += buffer.clear()
            lastRealFrameNs = 0L
        }
        LockSupport.unpark(thread)
    }

    fun close() {
        synchronized(lock) { running = false; stats.closeDropped += buffer.clear() }
        LockSupport.unpark(thread)
        try { thread.join(500) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        log?.invoke(summary("totals") + if (thread.isAlive) " worker still closing; final in-flight result unavailable" else "")
    }

    private fun summary(label: String): String = synchronized(lock) {
        "DualSense: HD haptics $label: frames=${stats.frames} stereo_samples_received=${stats.received} silent_frames=${stats.silentFrames} " +
            "malformed_frames=${stats.malformedFrames} reports_sent=${stats.reports} reports_failed=${stats.failed} mode_reports_failed=${stats.stateFailed} " +
            "stereo_samples_sent=${stats.samplesSent} idle_silence_skipped=${stats.idleSilenceSkipped} padded_samples=${stats.padded} partial_blocks=${stats.partial} " +
            "drops_latency_oldest=${stats.overflow} drops_stale_age=${stats.stale} drops_suppressed=${stats.suppressed} incoming_mute=${stats.suppressedMute} incoming_recovery=${stats.suppressedRecovery} drops_mute=${stats.muteDropped} drops_recovery=${stats.recoveryDropped} " +
            "drops_close=${stats.closeDropped} drops_transport=${stats.transportDropped} pending=${buffer.size} in_flight=$inFlight " +
            "gate_deferrals=${stats.gateDeferrals} underrun_waits=${stats.underruns} clipped_channel_samples=${stats.clipped} peak_queue_samples=${stats.peakQueue} " +
            "format=0x32 blocks=${if(singleBlock) 1 else 2} JVM-PCM-receive-to-BT-submit-complete ${stats.latency.summary()} BT_write ${stats.writeLatency.summary()} p99_us=${stats.writeLatency.p99Us()}"
    }

    private fun run() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
        var target: BluetoothDevice? = null
        var checkedAt = 0L
        var initialized: BluetoothDevice? = null
        var initializedGeneration = -1
        var counter = 0
        var nextAt = 0L // nominal 3 kHz timeline
        var eligibleAt = 0L // actual pacing floor after each send
        var active = false
        var waitingForFull = false
        var needsSilence = false
        var sentDigitalZero = false
        var lastLog = System.nanoTime()
        val block = ByteArray(blockSamples * 2)
        val times = LongArray(blockSamples)
        val ids = LongArray(blockSamples)
        while (running) {
            val now = System.nanoTime()
            stats.trace.emit(now, log)
            if (now - lastLog >= 5_000_000_000L) {
                lastLog = now
                if (synchronized(lock) { stats.frames > 0 }) log?.invoke(summary("cumulative"))
            }
            val transition = inputWatchdog.update(now, BtInputHealth.snapshot(), stats.reports > 0L && (inFlight || now - lastRealFrameNs < HdPcmBuffer.END_GAP_NS))
            if (transition != 0) {
                synchronized(lock) {
                    inputPaused = transition < 0
                    if(inputPaused) { stats.recoveryDropped += buffer.clear(); lastRealFrameNs = 0L }
                }
                active = false
                initialized = null
                needsSilence = false
                sentDigitalZero = false
                log?.invoke("HD_INPUT_WATCHDOG " + (if(inputPaused) "paused: input heartbeat >500ms while HD output active" else "resumed: new input heartbeat") )
            }
            if (inputPaused || blocked(now)) { active = false; LockSupport.parkNanos(2_000_000L); continue }
            val ready = synchronized(lock) {
                stats.stale += buffer.discardExpired(now, 60_000_000L)
                if (buffer.size == 0 && now - lastRealFrameNs >= HdPcmBuffer.END_GAP_NS) active = false
                buffer.ready(now, blockSamples, !active)
            }
            val silenceDue = !ready && needsSilence && now >= maxOf(nextAt, eligibleAt) &&
                synchronized(lock) { buffer.size == 0 }
            if (!ready && !silenceDue) {
                if (active && !waitingForFull && synchronized(lock) { buffer.size > 0 } && now >= nextAt) {
                    synchronized(lock) { stats.underruns++ }; waitingForFull = true
                }
                LockSupport.parkNanos(if (synchronized(lock) { buffer.size == 0 }) 10_000_000L else 1_000_000L)
                continue
            }
            if (!active) { nextAt = maxOf(now, eligibleAt); active = true }
            else if (now - nextAt > periodNs && synchronized(lock) { buffer.size <= blockSamples }) nextAt = now
            val dueAt = maxOf(nextAt, eligibleAt)
            if (now < dueAt) { LockSupport.parkNanos(dueAt - now); continue }
            if (now - checkedAt >= 500_000_000L || checkedAt == 0L) {
                target = sender.connectedController()
                checkedAt = now
            }
            val device = target
            if (device == null || !sender.available) {
                initialized = null
                LockSupport.parkNanos(5_000_000L)
                continue
            }
            // Never consume before acquiring the HID gate. A fair retry keeps
            // the actual samples queued instead of dropping each missed deadline.
            if (!HidTransportGate.tryFeedbackOutput()) {
                synchronized(lock) { stats.gateDeferrals++ }
                continue
            }
            try {
                if (!running || inputPaused || blocked(System.nanoTime())) continue
                val generation = modeGeneration
                if (initialized != device || initializedGeneration != generation) {
                    val stateReport = OutputReportBuilder.hapticsStateBluetooth(nextSequence(), restoreAudio = true)
                    log?.invoke("HD_MODE report=0x31 common_flags=" + stateReport.slice(3..6).joinToString(",") { (it.toInt() and 255).toString() } + " valid_flag2=" + (stateReport[3 + OutputReportBuilder.OFFSET_ENABLE_BITS_3].toInt() and 255))
                    if (!sender.send(device, stateReport)) {
                        synchronized(lock) { stats.stateFailed++ }
                        initialized = null
                        continue
                    }
                    initialized = device
                    initializedGeneration = generation
                    motorMode = false
                }
                val taken = synchronized(lock) {
                    stats.stale += buffer.discardExpired(System.nanoTime(), 60_000_000L)
                    if (!running || inputPaused || blocked(System.nanoTime()) || !buffer.ready(System.nanoTime(), blockSamples, false)) 0
                    else buffer.take(block, times, ids).also { inFlight = it > 0 }
                }
                if (taken == 0 && !silenceDue) continue
                if(taken == 0) {
                    if(synchronized(lock) { buffer.size != 0 }) continue
                    block.fill(0); ids.fill(-1L)
                }
                if(!running || blocked(System.nanoTime())) {
                    synchronized(lock) {
                        inFlight = false
                        if(!running) stats.closeDropped += taken
                        else if(menuMuted) stats.muteDropped += taken
                        else stats.recoveryDropped += taken
                    }
                    continue
                }
                // A prolonged digital-zero stream need not occupy the radio. First
                // submit a zero block, then discard only whole zero blocks; track
                // these separately from failed, stale or active-waveform samples.
                if(taken > 0 && sentDigitalZero && !needsSilence &&
                    block.all { it == 0.toByte() } && (lastNonzeroNs == 0L || now - lastNonzeroNs >= 300_000_000L)) {
                    synchronized(lock) { inFlight = false; stats.idleSilenceSkipped += taken }
                    nextAt += periodNs
                    eligibleAt = HapticSendCadence.nextAt(nextAt, now, now, periodNs)
                    continue
                }
                val report = if (singleBlock) OutputReportBuilder.hapticsBluetoothSingle(block, nextSequence(), counter, controllerBuffer)
                    else OutputReportBuilder.hapticsBluetoothDoubleCompact(block, nextSequence(), counter, controllerBuffer)
                val started = System.nanoTime()
                val ok = sender.send(device, report)
                val completed = System.nanoTime()
                BtInputHealth.noteWrite(completed, completed - started)
                synchronized(lock) {
                    inFlight = false
                    stats.writeLatency.record(completed - started)
                    stats.trace.sent(report, ids, taken, completed, ok, taken == 0)
                    if(ok) { needsSilence = block.any { it != 0.toByte() }; sentDigitalZero = !needsSilence }
                    if (ok) {
                        stats.reports++; stats.samplesSent += taken
                        stats.padded += blockSamples - taken
                        if (taken in 1 until blockSamples) stats.partial++
                        for (i in 0 until taken) stats.latency.record(completed - times[i])
                        counter = (counter + if (singleBlock) 1 else 2) and 255
                    } else {
                        stats.failed++; stats.transportDropped += taken; initialized = null
                    }
                }
                waitingForFull = false
                if (taken < blockSamples) active = false
                // Keep the nominal sample clock independent from an occasional slow
                // send. Bound recovery to 1.5x nominal start cadence; writes remain sequential.
                nextAt += periodNs
                eligibleAt = HapticSendCadence.nextAt(nextAt, started, completed, periodNs)
            } finally { HidTransportGate.end() }
        }
    }
}
