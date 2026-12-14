package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerTuningTest
{
    private fun feedback(mask: Int, strengths: IntArray): TriggerEffect
    {
        var packed = 0L
        for (z in strengths.indices) packed = packed or (((strengths[z] - 1).toLong() and 7L) shl (3 * z))
        return TriggerEffect.of(0x21, mask and 0xff, (mask shr 8) and 0xff, (packed and 0xff).toInt(), ((packed shr 8) and 0xff).toInt(),
            ((packed shr 16) and 0xff).toInt(), ((packed shr 24) and 0xff).toInt())
    }

    private fun zone(e: TriggerEffect, z: Int): Int
    {
        var packed = 0L
        for (i in 0 until 4) packed = packed or ((e.params[2 + i].toLong() and 0xff) shl (8 * i))
        return ((packed shr (3 * z)) and 7L).toInt() + 1
    }

    @Test fun unityReturnsTheSameObject()
    {
        val e = TriggerEffect.CONSTANT_RESISTANCE
        assertSame(e, TriggerTuning.scale(e, 1f))
    }

    @Test fun constantResistanceScalesForceAndKeepsStart()
    {
        val e = TriggerTuning.scale(TriggerEffect.of(0x01, 3, 110), 0.5f)
        assertEquals(0x01, e.mode)
        assertEquals(3, e.params[0].toInt())
        assertEquals(55, e.params[1].toInt() and 0xff)
        assertEquals(255, TriggerTuning.scale(TriggerEffect.of(0x01, 0, 200), 2f).params[1].toInt() and 0xff) // clamped
        assertEquals(0, TriggerTuning.scale(TriggerEffect.of(0x01, 0, 200), 0.001f).params[1].toInt() and 0xff)
    }

    @Test fun sectionResistanceScalesForceOnly()
    {
        val e = TriggerTuning.scale(TriggerEffect.of(0x02, 2, 7, 160), 0.25f)
        assertEquals(2, e.params[0].toInt()); assertEquals(7, e.params[1].toInt())
        assertEquals(40, e.params[2].toInt() and 0xff)
    }

    @Test fun feedbackScalesEachActiveZoneAndClamps()
    {
        val src = feedback(0b0000000111, intArrayOf(8, 4, 2))
        val half = TriggerTuning.scale(src, 0.5f)
        assertEquals(0x21, half.mode)
        assertEquals(4, zone(half, 0)); assertEquals(2, zone(half, 1)); assertEquals(1, zone(half, 2))
        assertEquals(0b111, (half.params[0].toInt() and 0xff) or ((half.params[1].toInt() and 0xff) shl 8))
        val double = TriggerTuning.scale(src, 2f)
        assertEquals(8, zone(double, 0)); assertEquals(8, zone(double, 1)); assertEquals(4, zone(double, 2)) // never above 8
        assertEquals(0, TriggerTuning.scale(src, 1.5f).params[1].toInt()) // mask high byte untouched
    }

    @Test fun feedbackZonesThatRoundToZeroAreDropped()
    {
        val src = feedback(0b11, intArrayOf(8, 1))
        val e = TriggerTuning.scale(src, 0.3f) // 8 -> 2, 1 -> 0 (dropped)
        assertEquals(0b01, e.params[0].toInt() and 0xff)
        assertEquals(2, zone(e, 0))
        // everything rounds to 0 -> off
        assertEquals(TriggerEffect.CLEAR.mode, TriggerTuning.scale(feedback(0b1, intArrayOf(1)), 0.2f).mode)
    }

    @Test fun weaponScalesStrengthAndKeepsZones()
    {
        val src = TriggerEffect.of(0x25, 0x24, 0x00, 6) // zones mask 0x0024, strength 7
        val e = TriggerTuning.scale(src, 0.5f)
        assertEquals(0x25, e.mode)
        assertEquals(0x24, e.params[0].toInt()); assertEquals(0, e.params[1].toInt())
        assertEquals(3, e.params[2].toInt() and 7) // 7 * 0.5 = 3.5 -> 4 -> stored 3
        assertEquals(7, TriggerTuning.scale(src, 3f).params[2].toInt() and 7) // clamped at 8 (stored 7)
        assertEquals(0x05, TriggerTuning.scale(TriggerEffect.of(0x25, 0x24, 0, 0), 0.2f).mode) // 1 * 0.2 -> 0 -> off
    }

    @Test fun vibrationScalesAmplitudeAndKeepsFrequency()
    {
        val base = feedback(0b11, intArrayOf(6, 8))
        val src = TriggerEffect(0x26, base.params.copyOf().also { it[8] = 30 })
        val e = TriggerTuning.scale(src, 0.5f)
        assertEquals(0x26, e.mode)
        assertEquals(3, zone(e, 0)); assertEquals(4, zone(e, 1))
        assertEquals(30, e.params[8].toInt())
    }

    @Test fun offAndUnknownModes()
    {
        assertSame(TriggerEffect.CLEAR, TriggerTuning.scale(TriggerEffect.CLEAR, 0.5f))
        assertSame(TriggerEffect.PULSE, TriggerTuning.scale(TriggerEffect.PULSE, 0.5f)) // 0x06: layout unknown, sent unchanged
        assertEquals(0x05, TriggerTuning.scale(TriggerEffect.PULSE, 0f).mode) // but 0 % switches everything off
        assertEquals(0x05, TriggerTuning.scale(TriggerEffect.of(0x21, 1, 0, 7), 0f).mode)
    }

    @Test fun bothTriggersAreScaled()
    {
        val e = TriggerTuning.scale(TriggerEffects(TriggerEffect.of(0x01, 0, 100), TriggerEffect.of(0x02, 0, 5, 80)), 0.5f)
        assertEquals(50, e.left.params[1].toInt() and 0xff)
        assertEquals(40, e.right.params[2].toInt() and 0xff)
    }

    @Test fun factorCombinesStrengthAndPs5Intensity()
    {
        assertEquals(1f, TriggerTuning.factor(TriggerSettings(100, true), Ps5Intensity.STRONG), 1e-6f)
        assertEquals(0.67f, TriggerTuning.factor(TriggerSettings(100, true), Ps5Intensity.MEDIUM), 1e-6f)
        assertEquals(0f, TriggerTuning.factor(TriggerSettings(100, true), Ps5Intensity.OFF), 1e-6f)
        assertEquals(1.5f, TriggerTuning.factor(TriggerSettings(150, false), Ps5Intensity.OFF), 1e-6f) // not following the PS5
        assertEquals(2f, TriggerTuning.factor(TriggerSettings(999, true), Ps5Intensity.STRONG), 1e-6f) // clamped to 200 %
        assertEquals(Ps5Intensity.STRONG, Ps5Intensity.fromChiaki(1)); assertEquals(Ps5Intensity.WEAK, Ps5Intensity.fromChiaki(3))
        assertEquals(Ps5Intensity.OFF, Ps5Intensity.fromChiaki(0)); assertEquals(Ps5Intensity.STRONG, Ps5Intensity.fromChiaki(42))
    }

    @Test fun describeIsReadable()
    {
        assertEquals("0x01 [00 6e 00 00 00 00 00 00 00 00]", TriggerTuning.describe(TriggerEffect.CONSTANT_RESISTANCE))
    }
}
