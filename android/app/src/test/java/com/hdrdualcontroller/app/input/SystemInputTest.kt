// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.input

import android.view.InputDevice
import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class SystemInputTest {
    @Test fun volumeKeysAreLocal() {
        assertTrue(SystemInput.isVolumeKey(KeyEvent.KEYCODE_VOLUME_UP))
        assertTrue(SystemInput.isVolumeKey(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertTrue(SystemInput.isVolumeKey(KeyEvent.KEYCODE_VOLUME_MUTE))
        assertFalse(SystemInput.isVolumeKey(KeyEvent.KEYCODE_BUTTON_MODE))
        assertFalse(SystemInput.isVolumeKey(KeyEvent.KEYCODE_MUTE))
        assertFalse(SystemInput.isVolumeKey(KeyEvent.KEYCODE_BUTTON_A))
    }

    @Test fun controllerSourcesRequireTheEntireMask() {
        assertFalse(SystemInput.gameController(InputDevice.SOURCE_KEYBOARD))
        assertFalse(SystemInput.gameController(InputDevice.SOURCE_DPAD))
        assertTrue(SystemInput.gameController(InputDevice.SOURCE_GAMEPAD))
        assertTrue(SystemInput.gameController(InputDevice.SOURCE_JOYSTICK))
        assertTrue(SystemInput.gameController(InputDevice.SOURCE_DPAD or InputDevice.SOURCE_GAMEPAD))
    }

    @Test fun remoteDpadAndMenuAreNotGamepadInput() {
        for(key in listOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_MENU)) {
            assertTrue(SystemInput.isTvRemoteNavigation(key, InputDevice.SOURCE_DPAD, InputDevice.SOURCE_KEYBOARD))
            assertFalse(SystemInput.isTvRemoteNavigation(key, InputDevice.SOURCE_GAMEPAD, InputDevice.SOURCE_GAMEPAD))
            assertFalse(SystemInput.isTvRemoteNavigation(key, InputDevice.SOURCE_DPAD,
                InputDevice.SOURCE_DPAD or InputDevice.SOURCE_GAMEPAD))
        }
        assertFalse(SystemInput.isTvRemoteNavigation(KeyEvent.KEYCODE_BUTTON_X, InputDevice.SOURCE_DPAD, 0))
        assertFalse(SystemInput.isTvRemoteNavigation(KeyEvent.KEYCODE_1, InputDevice.SOURCE_KEYBOARD, 0))
    }
}
