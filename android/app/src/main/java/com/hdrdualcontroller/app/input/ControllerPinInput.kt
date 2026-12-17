// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.input

import android.view.KeyEvent

/** First Sin's optional input shortcuts. Controller keys map to the same four-digit login entry as touch and keyboard. */
object ControllerPinInput {
    data class Key(val digit: Char, val label: String, val code: Int)
    val keys = listOf(
        Key('1', "←", KeyEvent.KEYCODE_DPAD_LEFT),
        Key('2', "↑", KeyEvent.KEYCODE_DPAD_UP),
        Key('3', "→", KeyEvent.KEYCODE_DPAD_RIGHT),
        Key('4', "↓", KeyEvent.KEYCODE_DPAD_DOWN),
        Key('5', "R1", KeyEvent.KEYCODE_BUTTON_R1),
        Key('6', "R2", KeyEvent.KEYCODE_BUTTON_R2),
        Key('7', "L1", KeyEvent.KEYCODE_BUTTON_L1),
        Key('8', "L2", KeyEvent.KEYCODE_BUTTON_L2),
        Key('9', "△", KeyEvent.KEYCODE_BUTTON_Y),
        Key('0', "□", KeyEvent.KEYCODE_BUTTON_X),
    )
    fun digit(code: Int): Char? = keys.firstOrNull { it.code == code }?.digit
    fun isController(eventSource: Int, deviceSources: Int): Boolean =
        SystemInput.gameController(eventSource) || SystemInput.gameController(deviceSources)
}


/** One console login request. A completed PIN is returned exactly once, not retained in UI state. */
data class LoginPinEntry(val digits: String = "", val submitted: Boolean = false) {
    fun update(value: String): Pair<LoginPinEntry, String?> {
        if(submitted) return this to null
        val filtered = value.filter { it in '0'..'9' }.take(4)
        return if(filtered.length == 4) LoginPinEntry(submitted = true) to filtered
        else LoginPinEntry(filtered) to null
    }
}
