// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.tanh

/**
 * NIXANI: user-selectable intensity of DualSense rumble and haptics (Settings > Controller).
 *
 * The PS5 haptics signal is mostly quiet (typical peaks are 5-25% of full scale), and the DualSense motors do not
 * turn below roughly 10-15% duty, so a straight 1:1 mapping feels faint and weak cues vanish. Rumble is therefore
 * shaped as: out = 255 * min(1, in/255 * gain) ^ exponent, with a minimum floor for any non-zero input. An exponent
 * below 1 lifts weak signals more than strong ones (compression), so detail stays while peaks still reach full power.
 * HD haptics (real waveform) only get a gentler gain plus a soft knee instead of hard clipping.
 */
enum class FeedbackIntensity(val id: Int, val rumbleGain: Float, val exponent: Float, val floor: Int, val hdGain: Float, val hdExponent: Float = 1f)
{
    // hdExponent < 1 lifts the weak parts of the HD haptics waveform (upward compression) while full-scale peaks stay at full scale.
    // v28 feedback: "just a constant rumbling". Gains of 1.8-3.0 saturated every motor value above ~35% and exponents of 0.55-0.65
    // flattened what was left, so light and heavy events felt the same. Less gain and gentler curves keep Max loud but dynamic.
    LOW(0, 0.7f, 1.0f, 0, 0.7f, 1.0f),
    MEDIUM(1, 1.0f, 0.9f, 12, 1.0f, 0.95f),
    HIGH(2, 1.4f, 0.85f, 18, 1.3f, 0.9f),
    MAX(3, 1.3f, 0.8f, 24, 1.8f, 0.85f);

    /** 0..255 in, 0..255 out. 0 stays 0 so the motors really stop. */
    fun shape(strength: Int): Int
    {
        if (strength <= 0) return 0
        val x = (strength.coerceAtMost(255) / 255f * rumbleGain).coerceAtMost(1f)
        val y = (255f * x.toDouble().pow(exponent.toDouble())).toInt()
        return maxOf(y, floor).coerceIn(0, 255)
    }

    fun label(): String = name.lowercase()

    companion object
    {
        val DEFAULT = HIGH
        fun fromId(id: Int): FeedbackIntensity = entries.firstOrNull { it.id == id } ?: DEFAULT

        /** Soft knee for HD haptics int8 samples: linear up to 96, then a smooth approach to 127 instead of hard clipping. */
        fun softClip(v: Float): Int
        {
            val a = abs(v)
            val out = if (a <= KNEE) a else KNEE + (127f - KNEE) * tanh(((a - KNEE) / (127f - KNEE)).toDouble()).toFloat()
            return Math.round(if (v < 0) -out else out).coerceIn(-128, 127)
        }

        /** Upward compression of an int8 sample: 127 * (|v|/127)^exponent, sign kept. exponent 1 = unchanged. */
        fun compand(v: Int, exponent: Float): Int
        {
            if (exponent >= 0.999f || v == 0) return v
            val n = (abs(v).coerceAtMost(127) / 127.0).pow(exponent.toDouble())
            val out = Math.round(127.0 * n).toInt()
            return if (v < 0) -out else out
        }
        private const val KNEE = 96f
    }
}
