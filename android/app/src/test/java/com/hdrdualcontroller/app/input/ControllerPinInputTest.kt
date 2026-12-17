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
        assertEquals('3', ControllerPinInput.digit(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertEquals('4', ControllerPinInput.digit(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals('5', ControllerPinInput.digit(KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals('6', ControllerPinInput.digit(KeyEvent.KEYCODE_BUTTON_R2))
        assertEquals('7', ControllerPinInput.digit(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals('8', ControllerPinInput.digit(KeyEvent.KEYCODE_BUTTON_L2))
        assertEquals('9', ControllerPinInput.digit(KeyEvent.KEYCODE_BUTTON_Y))
        assertEquals('0', ControllerPinInput.digit(KeyEvent.KEYCODE_BUTTON_X))
        assertNull(ControllerPinInput.digit(KeyEvent.KEYCODE_ENTER))
    }
    @Test fun tvRemoteIsNotGamepad() {
        assertFalse(ControllerPinInput.isController(InputDevice.SOURCE_DPAD, InputDevice.SOURCE_KEYBOARD))
        assertTrue(ControllerPinInput.isController(InputDevice.SOURCE_DPAD, InputDevice.SOURCE_GAMEPAD))
    }
}
