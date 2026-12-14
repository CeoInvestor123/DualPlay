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

	@Test
	fun weakSignalsAreLiftedAndOrderedByLevel()
	{
		val weak = 20
		val outs = FeedbackIntensity.entries.map { it.shape(weak) }
		assertTrue(outs.zipWithNext().all { (a, b) -> a <= b })
		assertTrue(FeedbackIntensity.HIGH.shape(weak) > weak * 1.8)
		assertTrue(FeedbackIntensity.MAX.shape(1) >= 24) // floor: any non-zero input moves the motor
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

	@Test
	fun defaultIsStrongerThanMedium()
	{
		assertEquals(FeedbackIntensity.HIGH, FeedbackIntensity.fromId(99))
		assertTrue(FeedbackIntensity.DEFAULT.shape(40) > FeedbackIntensity.MEDIUM.shape(40))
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

	@Test
	fun maxLiftsHdWeakSignalsMoreThanHigh()
	{
		val v = 8
		assertTrue(FeedbackIntensity.compand(v, FeedbackIntensity.MAX.hdExponent) > FeedbackIntensity.compand(v, FeedbackIntensity.HIGH.hdExponent))
		assertTrue(FeedbackIntensity.MAX.hdGain > FeedbackIntensity.HIGH.hdGain)
	}
}
