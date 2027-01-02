// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.bluetooth.BluetoothDevice
import android.util.Log
import java.util.concurrent.locks.LockSupport

/**
 * Háptica HD por Bluetooth: convierte la háptica de la PS5 (PCM estéreo int16 little-endian a 3000 Hz, ~30 muestras
 * cada 10 ms, solo mientras hay vibración) en reportes 0x39 de 2 bloques de 32 muestras int8 a 3000 Hz cada ~21,3 ms
 * (ver `OutputReportBuilder.hapticsBluetooth`). La PS5 ya entrega 3 kHz, así que no hay remuestreo: solo `>> 8`.
 *
 * Prioriza la LATENCIA: el primer bloque de una vibración sale en cuanto llega la primera muestra (completado con
 * silencio hasta 64 muestras), sin colchón previo; la cola se recorta a `MAX_QUEUE_SAMPLES` para que el retraso no
 * crezca; y el hilo para en silencio (la PS5 deja de mandar frames) para no enviar bloques vacíos.
 */
class HdHapticsStreamer(
	private val sender: DualSenseBluetoothSender,
	private val nextSequence: () -> Int,
	/** Multiplicador de la señal (1.0 = tal cual llega de la PS5). Se satura en int8. */
	private val gain: Float = 1f,
	/** Búfer interno de háptica del control (16..127); menos = menos retraso pero más riesgo de cortes. */
	private val controllerBuffer: Int = OutputReportBuilder.HAPTICS_BUFFER_LENGTH,
	/** true = reporte 0x32 (1 bloque de 32 muestras cada ~10,7 ms); false = 0x39 (2 bloques cada ~21,3 ms). */
	private val singleBlock: Boolean = false,
	/** NIXANI: upward compression exponent for weak parts of the waveform (1 = off), see FeedbackIntensity.hdExponent. */
	private val compandExponent: Float = 1f,
	/** NIXANI: "rumble from haptics" amount 0..1 (0 = off): a low-frequency tone with transient emphasis, see HapticBoost. */
	private val boostMix: Float = 0f,
	/** NIXANI: diagnostics sink (session log lines with the "DualSense:" prefix). */
	private val log: ((String) -> Unit)? = null
)
{
	private val blockSamples = if(singleBlock) 32 else 64
	private val maxQueueSamples = blockSamples * 3
	private val periodNs = blockSamples * 1_000_000_000L / OutputReportBuilder.HAPTICS_SAMPLE_RATE
	private val lock = Any()
	// Muestras estéreo int8 intercaladas (L, R, L, R...) en un anillo.
	private val ring = ByteArray(RING_SAMPLES * 2)
	private var head = 0 // en muestras
	private var count = 0 // en muestras
	@Volatile private var running = true
	private var packetCounter = 0
	@Volatile private var isolatedUntilNs = 0L
    @Volatile private var menuMuted = false
    @Volatile private var classicRumbleActive = false
    private val classicGeneration = java.util.concurrent.atomic.AtomicInteger()
    private fun blocked(now: Long) = menuMuted || classicRumbleActive || now < isolatedUntilNs

    /** Classic motor compatibility and PCM are mutually exclusive. Never replay queued PCM after a stop. */
    fun setClassicRumbleActive(active: Boolean) {
        if(classicRumbleActive == active) return
        classicRumbleActive = active
        classicGeneration.incrementAndGet()
        synchronized(lock) { statTrimmed += count; totalTrimmed += count; head = 0; count = 0 }
        LockSupport.unpark(thread)
    }

	// Estadísticas para afinar (se vuelcan al log cada STATS_PERIOD_NS).
	private var statFrames = 0
	private var statTrimmed = 0
	private var statPartial = 0 // bloques enviados incompletos (rellenados con silencio)
	private var statMaxQueued = 0
	private var statPeak = 0 // |muestra int16| máxima
	private var statSumSquares = 0.0
	private var statSamples = 0L
	private var statSendNs = 0L
	private var statSendMaxNs = 0L
	private var statSends = 0
	// NIXANI: extra diagnostics, per window and totals.
	private var statSamplesOut = 0L
	private var statOutPeak = 0
	private var statOutSumSquares = 0.0
	private var statClipped = 0
	private var statFailed = 0
	private var statLate = 0
	private var statInputPriorityDrops = 0
    private var statSuccessfulReports = 0
	private var statSynthFrames = 0
	private var totalFrames = 0L
	private var totalSent = 0L
	private var totalFailed = 0L
	private var totalTrimmed = 0L
	private var totalPartial = 0L
	private var activeWindows = 0
	private val boost = HapticBoost(boostMix)
	/** NIXANI: extra multiplier on top of [gain] (the PS5's own vibration intensity, 0..1); applies live. */
	@Volatile var gainScale = 1f
	@Volatile private var lastRealFrameNs = 0L
	private val thread = Thread(::run, "DualSenseHaptics").also { it.isDaemon = true; it.start() }

	/** Hilo de red de la sesión: no bloquea. `pcm` = estéreo int16 LE. */
	fun onFrame(pcm: ByteArray)
	{
		if(pcm.size < 4)
			return
		lastRealFrameNs = System.nanoTime()
		synchronized(lock)
		{
			if(blocked(System.nanoTime())) return
			statFrames++
			totalFrames++
			var i = 0
			while(i + 3 < pcm.size)
			{
				if(count == RING_SAMPLES) // lleno (no debería pasar por el recorte del hilo): se pierde la más vieja
				{
					head = (head + 1) % RING_SAMPLES
					count--
					statTrimmed++
					totalTrimmed++
				}
				val tail = (head + count) % RING_SAMPLES
				ring[tail * 2] = toInt8(pcm[i], pcm[i + 1], 0)
				ring[tail * 2 + 1] = toInt8(pcm[i + 2], pcm[i + 3], 1)
				count++
				i += 4
			}
			if(count > statMaxQueued) statMaxQueued = count
		}
		LockSupport.unpark(thread) // despierta al hilo si estaba en silencio
	}

	/** NIXANI: ms since the last real PS5 haptics frame (synthetic rumble waveforms only play when this is large). */
	fun realFrameAgeMs(): Long = if(lastRealFrameNs == 0L) Long.MAX_VALUE else (System.nanoTime() - lastRealFrameNs) / 1_000_000

	/** NIXANI: synthetic waveform (stereo int8, already at the final level, 3 kHz) for classic PS5 rumble; bypasses gain and compression. */
	fun onSynthFrame(stereoInt8: ByteArray)
	{
		synchronized(lock)
		{
			if(blocked(System.nanoTime())) return
			statSynthFrames++
			var i = 0
			while(i + 1 < stereoInt8.size)
			{
				if(count == RING_SAMPLES)
				{
					head = (head + 1) % RING_SAMPLES
					count--
					statTrimmed++
					totalTrimmed++
				}
				val tail = (head + count) % RING_SAMPLES
				ring[tail * 2] = stereoInt8[i]
				ring[tail * 2 + 1] = stereoInt8[i + 1]
				count++
				i += 2
			}
			if(count > statMaxQueued) statMaxQueued = count
		}
		LockSupport.unpark(thread)
	}

	/** Drop queued samples rather than replaying stale vibration after input recovery. */
    fun setMenuMuted(muted: Boolean) {
        menuMuted = muted
        if(muted) synchronized(lock) {
            statTrimmed += count; totalTrimmed += count
            head = 0; count = 0
        }
        LockSupport.unpark(thread)
    }

	fun discardBufferedFrames() {
		isolatedUntilNs = System.nanoTime() + 2_500_000_000L
		synchronized(lock) {
			statTrimmed += count
			totalTrimmed += count
			head = 0; count = 0
		}
	}

	fun close()
	{
		running = false
		LockSupport.unpark(thread)
		try { thread.join(500) } catch(_: InterruptedException) {}
		log?.invoke("DualSense: HD haptics totals: frames=" + totalFrames + " reports sent=" + totalSent + " failed=" + totalFailed +
			" dropped(trimmed samples)=" + totalTrimmed + " partial blocks=" + totalPartial)
	}

	/** int16 little-endian -> int8 (`>> 8`) con ganancia y saturación; actualiza las estadísticas de nivel. */
	private fun toInt8(lo: Byte, hi: Byte, ch: Int): Byte
	{
		val sample = ((hi.toInt() shl 8) or (lo.toInt() and 0xff)) // ya con signo
		val abs = if(sample < 0) -sample else sample
		if(abs > statPeak) statPeak = abs
		statSumSquares += sample.toDouble() * sample
		statSamples++
		var v = sample * gain * gainScale / 256f
		// Noise gate + transient-emphasis tone (HapticBoost). Quiet haptics get no tone and are not lifted by the compression below.
		v += boost.process(ch, v)
		if(v > 127f || v < -127f) statClipped++
		// Soft knee instead of hard clipping, then upward compression of the weak parts (FeedbackIntensity.hdExponent), only above the gate.
		val soft = FeedbackIntensity.softClip(v)
		val out = if(boost.gateOpen(ch)) FeedbackIntensity.compand(soft, compandExponent) else soft
		val ao = if(out < 0) -out else out
		if(ao > statOutPeak) statOutPeak = ao
		statOutSumSquares += out.toDouble() * out
		statSamplesOut++
		return out.toByte()
	}

	private fun run()
	{
		// Controller output must not compete at urgent-audio priority with actual playback.
		// Input dispatch has foreground priority; optional haptics must not outrank it.
		android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DEFAULT)
		var device: BluetoothDevice? = null
		var deviceCheckedAt = 0L
		var initializedDevice: BluetoothDevice? = null
        var seenClassicGeneration = 0
        var restoreAudio = false
		var nextAt = 0L
		var active = false
		var idleTicks = 0
		var first = true
		val block = ByteArray(blockSamples * 2)
		var sent = 0L
		var statsAt = System.nanoTime()
		while(running)
		{
			val now = System.nanoTime()
            val generation = classicGeneration.get()
            if(generation != seenClassicGeneration) {
                seenClassicGeneration = generation; initializedDevice = null; active = false; restoreAudio = true
            }
			if(blocked(now)) {
				synchronized(lock) { head = 0; count = 0 }
				active = false; initializedDevice = null
				LockSupport.parkNanos(10_000_000)
				continue
			}
			if(now - statsAt >= STATS_PERIOD_NS)
			{
				statsAt = now
				logStats(sent)
			}
			val queued = synchronized(lock) { count }
			if(!active)
			{
				if(queued == 0)
				{
					LockSupport.parkNanos(5_000_000) // en silencio; onFrame() lo despierta
					continue
				}
				active = true
				idleTicks = 0
				nextAt = now // el primer bloque sale ya, sin colchón
				first = true
			}
			if(now < nextAt)
			{
				LockSupport.parkNanos(minOf(nextAt - now, 2_000_000))
				continue
			}

			// En régimen estable solo se mandan bloques completos: si faltan muestras se espera hasta GRACE_NS (no se
			// mete silencio en medio de la vibración). El primer bloque de cada vibración sí sale parcial, sin espera.
			if(!first && queued < blockSamples && now < nextAt + GRACE_NS)
			{
				LockSupport.parkNanos(1_000_000)
				continue
			}
			if(first)
			{
				first = false
				initializedDevice = null
			}
			val taken = synchronized(lock)
			{
				// Recorte de latencia: si hay más de MAX_QUEUE_SAMPLES se descarta lo más viejo.
				if(count > maxQueueSamples)
				{
					val drop = count - maxQueueSamples
					head = (head + drop) % RING_SAMPLES
					count -= drop
					statTrimmed += drop
					totalTrimmed += drop
				}
				val n = minOf(count, blockSamples)
				block.fill(0)
				for(i in 0 until n)
				{
					val pos = (head + i) % RING_SAMPLES
					block[i * 2] = ring[pos * 2]
					block[i * 2 + 1] = ring[pos * 2 + 1]
				}
				head = (head + n) % RING_SAMPLES
				count -= n
				if(n in 1 until blockSamples) { statPartial++; totalPartial++ }
				n
			}
			if(taken == 0)
			{
				// Sin datos en este turno: tras dos turnos seguidos se considera silencio y el hilo se detiene.
				if(++idleTicks >= 2) active = false
				nextAt += periodNs
				continue
			}
			idleTicks = 0

			if(device == null || now - deviceCheckedAt > 1_000_000_000L)
			{
				device = sender.connectedController()
				deviceCheckedAt = now
			}
			val target = device
			if(target != null && sender.available && !blocked(System.nanoTime()))
			{
				if (HidTransportGate.tryFeedbackOutput()) {
				try {
				if(initializedDevice != target) {
					if(sendState(target, restoreAudio)) { initializedDevice = target; restoreAudio = false }
					else { statFailed++; totalFailed++ } // Still attempt PCM; state report failure is not proof of transport failure.
				}
				val report = if(singleBlock)
					OutputReportBuilder.hapticsBluetoothSingle(block, nextSequence(), packetCounter, controllerBuffer)
				else
					OutputReportBuilder.hapticsBluetooth(block, nextSequence(), packetCounter, controllerBuffer)
				packetCounter = (packetCounter + (if(singleBlock) 1 else 2)) and 0xff
				// Recovery can start while the state report is in flight. Do not send stale PCM.
				if(blocked(System.nanoTime())) continue
				val t0 = System.nanoTime()
				if(sender.send(target, report)) { sent++; totalSent++; statSuccessfulReports++ } else { statFailed++; totalFailed++; initializedDevice = null }
				val dt = System.nanoTime() - t0
				statSendNs += dt
				if(dt > statSendMaxNs) statSendMaxNs = dt
				statSends++
				} finally { HidTransportGate.end() }
				} else statInputPriorityDrops++ // Bounded fair wait missed; never send stale catch-up bursts.
			} else initializedDevice = null
			nextAt += periodNs
			// Never compress two reports into a catch-up burst after a slow Binder send.
			val sentAt = System.nanoTime()
			val pacedAt = HapticSendCadence.nextAt(nextAt, sentAt, periodNs)
			if(pacedAt != nextAt) statLate++
			nextAt = pacedAt
		}
		Log.i(TAG, "Háptica HD: $sent reportes enviados")
	}

	/** Estado del control para háptica HD (sin filtro paso-bajo ni reducción de potencia); una vez por vibración. */
	private fun sendState(device: BluetoothDevice, restoreAudio: Boolean): Boolean =
		sender.available && sender.send(device, OutputReportBuilder.hapticsStateBluetooth(nextSequence(), restoreAudio))

	private fun logStats(sent: Long)
	{
		val frames: Int
		val trimmed: Int
		val partial: Int
		val maxQueued: Int
		val peak: Int
		val rms: Double
		val outPeak: Int
		val outRms: Double
		val clipped: Int
		val synth: Int
		val sendAvgUs = if(statSends > 0) statSendNs / statSends / 1000 else 0
		val sendMaxUs = statSendMaxNs / 1000
		val sends = statSends
        val successfulReports = statSuccessfulReports
        statSuccessfulReports = 0
		val failed = statFailed
		val late = statLate
		val inputPriorityDrops = statInputPriorityDrops
		statInputPriorityDrops = 0
		statSendNs = 0; statSendMaxNs = 0; statSends = 0; statFailed = 0; statLate = 0
		synchronized(lock)
		{
			frames = statFrames; trimmed = statTrimmed; partial = statPartial; maxQueued = statMaxQueued; peak = statPeak
			rms = if(statSamples > 0) Math.sqrt(statSumSquares / statSamples) else 0.0
			outPeak = statOutPeak; outRms = if(statSamplesOut > 0) Math.sqrt(statOutSumSquares / statSamplesOut) else 0.0
			clipped = statClipped; synth = statSynthFrames
			statFrames = 0; statTrimmed = 0; statPartial = 0; statMaxQueued = 0; statPeak = 0; statSumSquares = 0.0; statSamples = 0
			statOutPeak = 0; statOutSumSquares = 0.0; statSamplesOut = 0; statClipped = 0; statSynthFrames = 0
		}
		if(frames == 0 && synth == 0 && sends == 0)
			return // nothing happened in this window
		activeWindows++
		// First 10 active seconds every second, then every 5th, so the log shows the level without flooding.
		if(activeWindows > 10 && activeWindows % 5 != 0)
			return
		val line = "DualSense: HD haptics [1 s #" + activeWindows + "]: in frames=" + frames + " (" + frames * 30 + " samples, 100/s expected) " +
			"peak=%.1f%% rms=%.1f%% of int16 full scale | out(int8) peak=%d/127 rms=%.1f gain=x%.2f compand=^%.2f boost=x%.2f clipped samples=%d | ".format(peak * 100.0 / 32768, rms * 100.0 / 32768, outPeak, outRms, gain, compandExponent, boostMix, clipped) +
			"reports sent=" + successfulReports + " attempts=" + sends + " failed=" + failed + " (0x" + (if(singleBlock) "32" else "39") + ", ~" + (if(singleBlock) 94 else 47) + "/s expected) " +
			"input-priority dropped blocks=" + inputPriorityDrops + " dropped samples=" + trimmed + " partial blocks=" + partial + " late resets=" + late + " queueMax=" + maxQueued * 1000 / OutputReportBuilder.HAPTICS_SAMPLE_RATE + "ms " +
			"send avg=" + sendAvgUs + "us max=" + sendMaxUs + "us" + (if(synth > 0) " synth frames=" + synth else "")
		Log.i(TAG, line)
		try { log?.invoke(line) } catch(_: Throwable) {}
	}

	private companion object
	{
		const val STATS_PERIOD_NS = 1_000_000_000L
		const val TAG = "DualPlay"
		const val RING_SAMPLES = 512
		const val GRACE_NS = 6_000_000L // espera máxima por un bloque completo
	}
}

