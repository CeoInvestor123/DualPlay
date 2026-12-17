package com.hdrdualcontroller.app.input

import android.view.InputDevice
import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class ControllerPinInputTest {
    @Test fun allDigitsHaveUniqueShortcuts() {
        assertEquals("1234567890", ControllerPinInput.keys.map { it.digit }.joinToString(""))
        assertEquals(10, ControllerPinInput.keys.map { it.code }.distinct().size)
        assertEquals('1', ControllerPinInput.digit(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals('2', ControllerPinInput.digit(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals('0', ControllerPinInput.digit(KeyEvent.KEYCODE_BUTTON_L1))
        assertNull(ControllerPinInput.digit(KeyEvent.KEYCODE_ENTER))
    }
    @Test fun tvRemoteIsNotGamepad() {
        assertFalse(ControllerPinInput.isController(InputDevice.SOURCE_DPAD, InputDevice.SOURCE_KEYBOARD))
        assertTrue(ControllerPinInput.isController(InputDevice.SOURCE_DPAD, InputDevice.SOURCE_GAMEPAD))
    }
}
