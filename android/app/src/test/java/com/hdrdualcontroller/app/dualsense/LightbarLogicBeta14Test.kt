package com.hdrdualcontroller.app.dualsense

import org.junit.Assert.*
import org.junit.Test
import kotlin.random.Random

class LightbarLogicBeta14Test {
    @Test fun intervalAndColors() {
        for(seconds in listOf(1, 3, 5, 10, 30)) assertEquals(seconds, LightbarLogic.interval(seconds))
        assertEquals(3, LightbarLogic.interval(0))
        assertEquals(3, LightbarLogic.interval(120))
        val random = Random(14)
        var previous: Int? = null
        val seen = mutableSetOf<Int>()
        repeat(500) {
            val next = LightbarLogic.nextRandom(previous, random)
            assertNotEquals(previous, next)
            assertTrue(next in LightbarLogic.RANDOM_PALETTE)
            previous = next
            seen.add(next)
        }
        assertTrue(0 in seen)
        assertTrue(0xFFE000 in seen)
    }
    @Test fun smoothlyDimAndRestoreOriginalModes() {
        assertEquals(0, LightbarLogic.dim(0xFFFFFF, 0f))
        assertEquals(0xFFFFFF, LightbarLogic.dim(0xFFFFFF, 1f))
        assertEquals(0x800080, LightbarLogic.interpolate(0xFF0000, 0x0000FF, 0.5f))
        assertEquals(0xFF0000, LightbarLogic.effective(0xFF0000, 0x0000FF))
        assertEquals(0x0000FF, LightbarLogic.effective(null, 0x0000FF))
        assertEquals(0, LightbarLogic.effective(0, 0xFFFFFF))
    }
}
