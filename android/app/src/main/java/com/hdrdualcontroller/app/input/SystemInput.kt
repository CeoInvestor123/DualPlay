// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.input

import android.view.InputDevice
import android.view.KeyEvent

/** Pure key classification: no Android services, so it can be tested on the JVM. */
object SystemInput {
    fun isVolumeKey(keyCode: Int) = when(keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> true
        else -> false
    }

    private fun fromSource(sources: Int, source: Int) = (sources and source) == source
    private fun gameController(sources: Int) =
        fromSource(sources, InputDevice.SOURCE_GAMEPAD) || fromSource(sources, InputDevice.SOURCE_JOYSTICK)

    /** DPAD and KEYBOARD share class bits with GAMEPAD; require the complete source mask. */
    fun isTvRemoteNavigation(keyCode: Int, eventSource: Int, deviceSources: Int): Boolean {
        if(gameController(eventSource) || gameController(deviceSources)) return false
        return when(keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_MENU -> true
            else -> false
        }
    }
}
