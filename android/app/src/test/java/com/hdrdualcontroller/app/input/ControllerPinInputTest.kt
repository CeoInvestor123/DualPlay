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
    @Test fun autoSubmitFourDigitsExactlyOnceIncludingLeadingZero() {
        var entry = LoginPinEntry()
        for(digit in "012") {
            val (next, pin) = entry.update(entry.digits + digit)
            assertNull(pin)
            entry = next
        }
        val (waiting, pin) = entry.update(entry.digits + "3")
        assertEquals("0123", pin)
        assertTrue(waiting.submitted)
        assertEquals("", waiting.digits)
        assertNull(waiting.update("5678").second)
        assertEquals("5678", LoginPinEntry().update("5678").second)
    }
    @Test fun editsAndPasteUseSameValidation() {
        assertEquals("12", LoginPinEntry().update("1a2").first.digits)
        assertNull(LoginPinEntry("123").update("12").second)
        assertEquals("0034", LoginPinEntry().update("00 34").second)
    }
    @Test fun controllerShortcutsSubmitTheIntendedFourDigitPin() {
        val codes = listOf(
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_X)
        var entry = LoginPinEntry()
        var submitted: String? = null
        for(code in codes) {
            val digit = ControllerPinInput.digit(code) ?: error("missing digit")
            val (next, pin) = entry.update(entry.digits + digit)
            entry = next
            if(pin != null) submitted = pin
        }
        assertEquals("1290", submitted)
        assertTrue(entry.submitted)
    }

    @Test fun tvRemoteIsNotGamepad() {
        assertFalse(ControllerPinInput.isController(InputDevice.SOURCE_DPAD, InputDevice.SOURCE_KEYBOARD))
        assertTrue(ControllerPinInput.isController(InputDevice.SOURCE_DPAD, InputDevice.SOURCE_GAMEPAD))
    }
}

