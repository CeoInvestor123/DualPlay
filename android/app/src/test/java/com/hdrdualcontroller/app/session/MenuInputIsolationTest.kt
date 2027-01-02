package com.hdrdualcontroller.app.session

import com.hdrdualcontroller.app.lib.ControllerState
import org.junit.Assert.*
import org.junit.Test

class MenuInputIsolationTest {
    @Test fun delayedPsReleaseCannotInterruptGameplayOrLaterPulse() {
        val pulse = MenuPulse()
        val first = pulse.begin()!!
        assertNull(pulse.begin())
        assertTrue(pulse.cancel())
        assertFalse(pulse.finish(first))
        val second = pulse.begin()!!
        assertFalse(pulse.finish(first))
        assertTrue(pulse.finish(second))
        assertFalse(pulse.finish(second))
    }

    @Test fun heldNavigationIsNeutralWhileFreshControlsPass() {
        val gate = MenuReleaseGate()
        val down = ControllerState.BUTTON_CROSS
        val fresh = ControllerState.BUTTON_PS
        gate.capture(ControllerState(buttons = down, leftX = 20000, l2State = 225U))
        val held = gate.filter(ControllerState(buttons = down or fresh, leftX = 20000, rightX = 12000, l2State = 225U))
        assertEquals(fresh, held.buttons)
        assertEquals(0, held.leftX.toInt())
        assertEquals(12000, held.rightX.toInt())
        assertEquals(0, held.l2State.toInt())
        gate.filter(ControllerState())
        val pressedAgain = gate.filter(ControllerState(buttons = down, leftX = 20000, l2State = 225U))
        assertEquals(down, pressedAgain.buttons)
        assertEquals(20000, pressedAgain.leftX.toInt())
        assertEquals(225, pressedAgain.l2State.toInt())
    }
}
