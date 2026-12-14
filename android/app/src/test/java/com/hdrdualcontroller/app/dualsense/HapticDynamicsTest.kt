package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HapticDynamicsTest
{
    private fun samples(ms: Int) = ms * 3

    @Test fun silenceStaysSilent()
    {
        val boost = HapticBoost(1f)
        var peak = 0f
        repeat(3000) { peak = maxOf(peak, Math.abs(boost.process(0, 0f)), Math.abs(boost.process(1, 0f))) }
        assertEquals(0f, peak, 0f)
        assertFalse(boost.gateOpen(0))
    }

    @Test fun quietHapticsAreGated()
    {
        val boost = HapticBoost(1f)
        var peak = 0f
        for (i in 0 until 3000) peak = maxOf(peak, Math.abs(boost.process(0, if (i % 2 == 0) 3f else -3f))) // ~2 % of full scale
        assertEquals(0f, peak, 0f)
        assertFalse(boost.gateOpen(0))
    }

    @Test fun impulseDecaysWithin100ms()
    {
        val boost = HapticBoost(1f)
        var peak = 0f
        peak = maxOf(peak, Math.abs(boost.process(0, 100f)))
        for (i in 1 until samples(200))
        {
            val out = Math.abs(boost.process(0, 0f))
            peak = maxOf(peak, out)
            if (i >= samples(100)) assertEquals("tone must be gone after 100 ms (sample $i)", 0f, out, 0f)
        }
        assertTrue(peak > 0f)
        assertTrue(boost.level(0) < 0.5f) // envelope itself is at the floor
    }

    @Test fun attackIsFastAndTransientsBeatSteadySignals()
    {
        val boost = HapticBoost(1f)
        var onset = 0f
        for (i in 0 until samples(10)) onset = maxOf(onset, Math.abs(boost.process(0, if (i % 2 == 0) 80f else -80f)))
        var late = 0f
        for (i in 0 until samples(1500)) { boost.process(0, if (i % 2 == 0) 80f else -80f) }
        for (i in 0 until samples(100)) late = maxOf(late, Math.abs(boost.process(0, if (i % 2 == 0) 80f else -80f)))
        assertTrue("onset $onset should exceed steady $late", onset > late * 1.5f)
        assertTrue(boost.level(0) > 60f)
    }

    @Test fun toneIsProportionalAndMixScalesIt()
    {
        fun peak(level: Float, mix: Float): Float
        {
            val boost = HapticBoost(mix)
            var p = 0f
            for (i in 0 until samples(300)) p = maxOf(p, Math.abs(boost.process(0, if (i % 2 == 0) level else -level)))
            return p
        }
        assertTrue(peak(100f, 1f) > peak(30f, 1f) * 2f) // contrast between light and heavy kept
        assertTrue(peak(100f, 0.25f) < peak(100f, 1f) * 0.3f)
        assertEquals(0f, peak(100f, 0f), 0f) // 0 % = off, but the gate still runs
        val off = HapticBoost(0f); repeat(100) { off.process(0, 100f) }
        assertTrue(off.gateOpen(0))
    }

    @Test fun classicRumbleFollowsTheGameAndStops()
    {
        val synth = RumbleSynth()
        val frame = ByteArray(60)
        var heavyPeak = 0
        repeat(30) { synth.fill(frame, 100, 0); for (i in frame.indices step 2) heavyPeak = maxOf(heavyPeak, Math.abs(frame[i].toInt())) }
        assertTrue("reaches the game's value (peak $heavyPeak)", heavyPeak in 85..100)
        assertTrue(synth.amplitude(1) == 0f) // right motor never asked
        // step to 0: smoothed ~15 ms, silent within 100 ms (10 frames of 10 ms)
        repeat(10) { synth.fill(frame, 0, 0) }
        assertFalse(synth.active)
        var last = 0
        synth.fill(frame, 0, 0); for (b in frame) last = maxOf(last, Math.abs(b.toInt()))
        assertEquals(0, last)
    }

    @Test fun classicRumbleSmoothingHasNoClick()
    {
        val synth = RumbleSynth()
        val frame = ByteArray(60)
        synth.fill(frame, 120, 120)
        val first = Math.abs(frame[0].toInt()) + Math.abs(frame[2].toInt())
        assertTrue("first samples are ramping, not a hard step ($first)", first < 20)
    }

    @Test fun heavierRumbleIsLowerFrequency()
    {
        fun crossings(target: Int): Int
        {
            val synth = RumbleSynth(); val frame = ByteArray(60); var n = 0; var prev = 0
            repeat(100) { synth.fill(frame, target, 0); for (i in frame.indices step 2) { val v = frame[i].toInt(); if (prev < 0 && v >= 0) n++; prev = v } }
            return n
        }
        assertTrue(crossings(120) < crossings(20))
    }

    @Test fun maxIsLoudButDynamic()
    {
        val max = FeedbackIntensity.MAX
        assertEquals(255, max.shape(255))
        assertTrue("light 40 stays well below heavy 200", max.shape(40) * 2 < max.shape(200))
        assertTrue("mid values are not already saturated", max.shape(100) < 255 && max.shape(100) > max.shape(50))
        assertTrue(max.shape(150) < 255) // v28: everything above ~85 was 255
    }
}
