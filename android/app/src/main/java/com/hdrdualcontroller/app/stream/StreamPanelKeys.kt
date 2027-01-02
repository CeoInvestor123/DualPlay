// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.stream

import android.view.KeyEvent

/** The caller limits these actions to the connected options panel, never gameplay or PIN entry. */
internal object StreamPanelKeys {
    enum class Action { CONFIRM, BACK, PASS }
    fun enabled(controller: Boolean, panelOpen: Boolean, mappingOpen: Boolean,
                lightbarOpen: Boolean, paused: Boolean, connected: Boolean): Boolean =
        controller && panelOpen && !mappingOpen && !lightbarOpen && !paused && connected

    /** One direction per stick deflection. A neutral sample rearms the next navigation press. */
    fun stickDirection(x: Float, y: Float): Int = when {
        maxOf(kotlin.math.abs(x), kotlin.math.abs(y)) < 0.65f -> KeyEvent.KEYCODE_UNKNOWN
        kotlin.math.abs(x) > kotlin.math.abs(y) -> if(x > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        else -> if(y > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
    }

    fun action(keyCode: Int): Action = when(keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> Action.CONFIRM
        KeyEvent.KEYCODE_BUTTON_B -> Action.BACK
        else -> Action.PASS
    }
}
