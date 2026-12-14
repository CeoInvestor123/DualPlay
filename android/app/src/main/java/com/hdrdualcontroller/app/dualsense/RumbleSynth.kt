// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import kotlin.math.exp
import kotlin.math.sin

/**
 * NIXANI: synthetic waveform for classic PS5 rumble (left = heavy motor, right = light motor) played through the HD haptics path.
 * v27 held a constant-amplitude 60/150 Hz sine at half the game's value with no smoothing. Now the amplitude follows the game's
 * motor values directly, smoothed with a ~15 ms one-pole filter (no clicks, no sustain beyond what the game sends: after a 0 it is
 * silent within ~80 ms), and the frequency drops as the motor value rises (heavier = lower).
 */
class RumbleSynth(private val sampleRate: Int = 3000)
{
    private val amplitude = FloatArray(2)
    private val phase = FloatArray(2)
    private val alpha = (1.0 - exp(-1.0 / (SMOOTH_S * sampleRate))).toFloat()

    /** True while either channel is still audible (so the caller keeps feeding frames after the game's value fell to 0). */
    val active: Boolean get() = amplitude[0] >= SILENT || amplitude[1] >= SILENT

    fun amplitude(channel: Int): Float = amplitude[channel]

    /** Fills [frame] (stereo int8, interleaved) following the targets (0..127 per channel). */
    fun fill(frame: ByteArray, targetLeft: Int, targetRight: Int)
    {
        val targets = floatArrayOf(targetLeft.coerceIn(0, 127).toFloat(), targetRight.coerceIn(0, 127).toFloat())
        var i = 0
        while (i + 1 < frame.size)
        {
            for (ch in 0..1)
            {
                amplitude[ch] += (targets[ch] - amplitude[ch]) * alpha
                if (targets[ch] == 0f && amplitude[ch] < SILENT) amplitude[ch] = 0f
                val level = amplitude[ch] / 127f
                val hz = if (ch == 0) 80f - 30f * level else 190f - 60f * level
                phase[ch] += hz * 2f * Math.PI.toFloat() / sampleRate
                if (phase[ch] > 2f * Math.PI.toFloat()) phase[ch] -= 2f * Math.PI.toFloat()
                frame[i + ch] = Math.round(sin(phase[ch].toDouble()) * amplitude[ch]).toInt().coerceIn(-127, 127).toByte()
            }
            i += 2
        }
    }

    companion object
    {
        const val SMOOTH_S = 0.015f
        const val SILENT = 0.5f
    }
}
