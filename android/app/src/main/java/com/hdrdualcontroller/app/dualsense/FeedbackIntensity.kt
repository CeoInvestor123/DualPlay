// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.tanh

/** Classic rumble is linear in Natural, with optional user-selected boosts. HD gain remains separately configurable. */
enum class FeedbackIntensity(val id: Int, val rumbleGain: Float, val exponent: Float, val floor: Int, val hdGain: Float, val hdExponent: Float = 1f)
{
    LOW(0, 0.7f, 1f, 0, 0.7f),
    MEDIUM(1, 1f, 1f, 0, 1f),
    HIGH(2, 1.4f, 1f, 0, 1.3f);

    /** 0..255 in, 0..255 out. 0 stays 0 so the motors really stop. */
    fun shape(strength: Int): Int
    {
        if (strength <= 0) return 0
        if (this == MEDIUM) return strength.coerceIn(0, 255)
        val x = (strength.coerceAtMost(255) / 255f * rumbleGain).coerceAtMost(1f)
        val y = (255f * x.toDouble().pow(exponent.toDouble())).toInt()
        return maxOf(y, floor).coerceIn(0, 255)
    }

    fun label(): String = when(this) { LOW -> "Light"; MEDIUM -> "Natural"; HIGH -> "Strong" }

    companion object
    {
        val DEFAULT = MEDIUM
        val MAX = HIGH // legacy ID/constant compatibility; no separate Max preset
        fun fromId(id: Int): FeedbackIntensity = if(id == 3) HIGH else entries.firstOrNull { it.id == id } ?: DEFAULT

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
