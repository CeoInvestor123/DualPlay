package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackIntensityTest
{
	@Test
	fun zeroStaysZeroAndMaxStaysMax()
	{
		for(level in FeedbackIntensity.entries)
		{
			assertEquals(0, level.shape(0))
			if(level == FeedbackIntensity.LOW) assertTrue(level.shape(255) in 150..254) // low deliberately tops out below full power
			else assertEquals(255, level.shape(255))
		}
	}

    @Test fun naturalIsExactForAllMotorValues() {
        for(i in 0..255) assertEquals(i, FeedbackIntensity.DEFAULT.shape(i))
        assertEquals("Natural", FeedbackIntensity.DEFAULT.label())
        assertTrue(FeedbackIntensity.HIGH.shape(20) > 20)
        assertTrue(FeedbackIntensity.LOW.shape(20) < 20)
    }

	@Test
	fun shapeIsMonotonic()
	{
		for(level in FeedbackIntensity.entries)
		{
			var last = 0
			for(i in 0..255)
			{
				val v = level.shape(i)
				assertTrue(v >= last)
				last = v
			}
		}
	}

	@Test
	fun softClipIsLinearThenSmooth()
	{
		assertEquals(50, FeedbackIntensity.softClip(50f))
		assertEquals(-50, FeedbackIntensity.softClip(-50f))
		assertTrue(FeedbackIntensity.softClip(300f) in 120..127)
		assertTrue(FeedbackIntensity.softClip(200f) < FeedbackIntensity.softClip(400f) + 1)
	}

    @Test fun defaultIsNaturalAndStrongIsOptional() {
        assertEquals(FeedbackIntensity.MEDIUM, FeedbackIntensity.fromId(99))
        assertEquals(40, FeedbackIntensity.DEFAULT.shape(40))
        assertEquals(FeedbackIntensity.HIGH, FeedbackIntensity.fromId(3))
    }

	@Test
	fun compandLiftsWeakSamplesAndKeepsPeaks()
	{
		assertEquals(0, FeedbackIntensity.compand(0, 0.65f))
		assertEquals(127, FeedbackIntensity.compand(127, 0.65f))
		assertEquals(-127, FeedbackIntensity.compand(-127, 0.65f))
		assertEquals(17, FeedbackIntensity.compand(17, 1f)) // exponent 1 = off
		assertTrue(FeedbackIntensity.compand(10, 0.65f) > 20)
		assertTrue(FeedbackIntensity.compand(-10, 0.65f) < -20)
		var last = 0
		for(v in 0..127)
		{
			val c = FeedbackIntensity.compand(v, 0.65f)
			assertTrue(c >= last)
			last = c
		}
	}

    @Test fun hdGainAtNaturalIsUnity() {
        assertEquals(1f, FeedbackIntensity.DEFAULT.hdGain, 0f)
        assertEquals(1f, FeedbackIntensity.DEFAULT.hdExponent, 0f)
    }
}
