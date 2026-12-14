// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

/**
 * NIXANI: "Rumble from haptics" tone generator, one instance per HD haptics stream (2 channels, 3 kHz samples, int8 scale).
 *
 * v27 used an envelope with a 0.5 attack and 0.03 release per sample that never really let go while any haptics were present,
 * plus a fixed 80/120 Hz sine, so every game felt like one constant rumble. This version is dynamic:
 *  - fast envelope: ~1 ms attack, ~25 ms release, so an impulse is gone in well under 100 ms;
 *  - transient emphasis: the tone follows (fast - slow envelope), the slow one having a ~200 ms time constant, so onsets
 *    (hits, shots) are stronger than a steady signal, which only gets a light proportional tone;
 *  - noise gate with hysteresis on the fast envelope: quiet haptics produce no tone at all (and are not lifted by compression);
 *  - tone frequency falls as the level rises (heavier = lower);
 *  - [mix] 0..1 scales the whole tone (0 = off, the gate/envelope still run for the compression gate).
 */
class HapticBoost(private val mix: Float, sampleRate: Int = 3000)
{
    private val fast = FloatArray(2)
    private val slow = FloatArray(2)
    private val open = BooleanArray(2)
    private val phase = FloatArray(2)
    private val attack = coefficient(ATTACK_S, sampleRate)
    private val release = coefficient(RELEASE_S, sampleRate)
    private val slowCoefficient = coefficient(SLOW_S, sampleRate)
    private val twoPiOverRate = (2.0 * Math.PI / sampleRate).toFloat()

    /** Fast envelope of the channel, int8 units (0..127). */
    fun level(channel: Int): Float = fast[channel]

    /** True while the channel is above the noise gate. */
    fun gateOpen(channel: Int): Boolean = open[channel]

    /** [v] = one haptics sample after gain, int8 scale. Returns the tone sample to add to it (0 when gated or mix is 0). */
    fun process(channel: Int, v: Float): Float
    {
        val a = abs(v)
        val f = fast[channel]
        fast[channel] = f + (a - f) * (if (a > f) attack else release)
        slow[channel] += (fast[channel] - slow[channel]) * slowCoefficient
        if (open[channel]) { if (fast[channel] < GATE_CLOSE) open[channel] = false }
        else if (fast[channel] > GATE_OPEN) open[channel] = true
        if (mix <= 0f || !open[channel]) return 0f
        val transient = max(0f, fast[channel] - slow[channel])
        val amplitude = mix * (STEADY * fast[channel] + TRANSIENT * transient)
        val level = (fast[channel] / 127f).coerceAtMost(1f)
        val hz = (if (channel == 0) 110f - 45f * level else 170f - 50f * level) // heavier = lower
        phase[channel] += hz * twoPiOverRate
        if (phase[channel] > 2f * Math.PI.toFloat()) phase[channel] -= 2f * Math.PI.toFloat()
        return sin(phase[channel].toDouble()).toFloat() * amplitude
    }

    companion object
    {
        const val ATTACK_S = 0.001f
        const val RELEASE_S = 0.025f
        const val SLOW_S = 0.2f
        const val GATE_OPEN = 6f
        const val GATE_CLOSE = 3f
        const val STEADY = 0.2f
        const val TRANSIENT = 0.8f
        fun coefficient(tauSeconds: Float, sampleRate: Int): Float = (1.0 - exp(-1.0 / (tauSeconds * sampleRate))).toFloat()
    }
}
