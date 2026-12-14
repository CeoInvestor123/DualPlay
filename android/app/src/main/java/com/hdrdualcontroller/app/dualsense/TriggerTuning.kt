// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import kotlin.math.roundToInt

/**
 * NIXANI: the PS5's own Vibration / Trigger Intensity system settings (Off, Weak, Medium, Strong). The console reports them in its pad-info
 * packet; chiaki-ng maps them to ChiakiDualSenseEffectIntensity (Off 0, Strong 1, Medium 2, Weak 3). [factor] is the scale applied on top
 * of the user's own setting: Strong = unchanged, Off = nothing.
 */
enum class Ps5Intensity(val id: Int, val factor: Float)
{
    OFF(0, 0f), STRONG(1, 1f), MEDIUM(2, 0.67f), WEAK(3, 0.4f);

    companion object
    {
        fun fromChiaki(value: Int): Ps5Intensity = entries.firstOrNull { it.id == value } ?: STRONG
    }
}

/** Settings > Controller: adaptive trigger strength (0..200 %, one value for L2 and R2) and whether the PS5's trigger intensity is followed. */
class TriggerSettings(val strengthPercent: Int = DEFAULT_PERCENT, val followPs5: Boolean = true)
{
    companion object { const val DEFAULT_PERCENT = 100 }
}

/**
 * NIXANI: scaling of the force parameters of the PS5 trigger effects before they are sent to the DualSense.
 *
 * Layouts (the PS5 sends the same bytes a game would give the controller; modes per the community-documented DualSense effect set, SDL
 * test effects and the Sony effect library). Parameters are the 10 bytes after the mode byte:
 *  - 0x01 constant resistance: [0] start, [1] force 0..255            -> force scaled
 *  - 0x02 section resistance:  [0] start, [1] end, [2] force 0..255   -> force scaled
 *  - 0x21 feedback:  [0..1] active-zone mask (10 zones), [2..5] 3 bits per zone = strength-1 (1..8)  -> strengths scaled
 *  - 0x25 weapon:    [0..1] start/stop zone mask, [2] strength-1 (1..8)                                -> strength scaled
 *  - 0x26 vibration: [0..1] active-zone mask, [2..5] 3 bits per zone = amplitude-1 (1..8), [8] frequency -> amplitudes scaled
 *  - 0x05 off: untouched. Any other mode (0x06 pulse, 0x22..0x24, 0x27.. calibration/machine variants): sent unchanged, the layout of
 *    their force fields is not known well enough to scale them safely.
 * A factor of 0 turns any effect into 0x05 (off); a scaled effect whose forces all round to 0 does too. Results are clamped to the valid range of each field.
 */
object TriggerTuning
{
    const val MODE_CONSTANT = 0x01
    const val MODE_SECTION = 0x02
    const val MODE_OFF = 0x05
    const val MODE_FEEDBACK = 0x21
    const val MODE_WEAPON = 0x25
    const val MODE_VIBRATION = 0x26
    const val ZONES = 10

    fun factor(settings: TriggerSettings, ps5: Ps5Intensity): Float =
        settings.strengthPercent.coerceIn(0, 200) / 100f * (if (settings.followPs5) ps5.factor else 1f)

    /** True when [mode] has force fields this class knows how to scale. */
    fun isScalable(mode: Int): Boolean = mode == MODE_CONSTANT || mode == MODE_SECTION || mode == MODE_FEEDBACK || mode == MODE_WEAPON || mode == MODE_VIBRATION

    fun scale(effects: TriggerEffects, factor: Float): TriggerEffects =
        if (isUnity(factor)) effects else TriggerEffects(scale(effects.left, factor), scale(effects.right, factor))

    fun scale(effect: TriggerEffect, factor: Float): TriggerEffect
    {
        if (isUnity(factor) || effect.mode == MODE_OFF) return effect
        if (factor <= 0f) return TriggerEffect.CLEAR // 0 % (or the PS5 set trigger intensity to Off): every mode is switched off
        if (!isScalable(effect.mode)) return effect
        val p = effect.params.copyOf()
        when (effect.mode)
        {
            MODE_CONSTANT -> p[1] = scaleByte(p[1], factor)
            MODE_SECTION -> p[2] = scaleByte(p[2], factor)
            MODE_FEEDBACK, MODE_VIBRATION ->
            {
                var mask = (p[0].toInt() and 0xff) or ((p[1].toInt() and 0xff) shl 8)
                var packed = 0L
                for (i in 0 until 4) packed = packed or ((p[2 + i].toLong() and 0xff) shl (8 * i))
                for (zone in 0 until ZONES)
                {
                    if (mask and (1 shl zone) == 0) continue
                    val strength = ((packed shr (3 * zone)) and 7L).toInt() + 1
                    val scaled = scaleStrength(strength, factor)
                    if (scaled == 0) mask = mask and (1 shl zone).inv()
                    packed = (packed and (7L shl (3 * zone)).inv()) or (((maxOf(scaled, 1) - 1).toLong() and 7L) shl (3 * zone))
                }
                if (mask and ((1 shl ZONES) - 1) == 0) return TriggerEffect.CLEAR
                p[0] = (mask and 0xff).toByte()
                p[1] = ((mask shr 8) and 0xff).toByte()
                for (i in 0 until 4) p[2 + i] = ((packed shr (8 * i)) and 0xff).toByte()
            }
            MODE_WEAPON ->
            {
                val scaled = scaleStrength((p[2].toInt() and 7) + 1, factor)
                if (scaled == 0) return TriggerEffect.CLEAR
                p[2] = (((p[2].toInt() and 7.inv()) or ((scaled - 1) and 7))).toByte()
            }
        }
        return TriggerEffect(effect.mode, p)
    }

    /** "0x21 [07 00 ...]" for the session log. */
    fun describe(effect: TriggerEffect): String =
        "0x%02x [%s]".format(effect.mode, effect.params.joinToString(" ") { "%02x".format(it.toInt() and 0xff) })

    private fun isUnity(factor: Float) = factor > 0.999f && factor < 1.001f

    private fun scaleByte(value: Byte, factor: Float): Byte = (((value.toInt() and 0xff) * factor).roundToInt()).coerceIn(0, 255).toByte()

    /** strength 1..8 -> 0..8 (0 = the zone is dropped). */
    private fun scaleStrength(strength: Int, factor: Float): Int = (strength * factor).roundToInt().coerceIn(0, 8)
}
