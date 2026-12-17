// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.input

import android.view.KeyEvent

/** First Sin's optional input shortcuts. The existing four-digit PIN submission is unchanged. */
object ControllerPinInput {
    data class Key(val digit: Char, val label: String, val code: Int)
    val keys = listOf(
        Key('1', "←", KeyEvent.KEYCODE_DPAD_LEFT),
        Key('2', "↑", KeyEvent.KEYCODE_DPAD_UP),
        Key('3', "→", KeyEvent.KEYCODE_DPAD_RIGHT),
        Key('4', "↓", KeyEvent.KEYCODE_DPAD_DOWN),
        Key('5', "□", KeyEvent.KEYCODE_BUTTON_X),
        Key('6', "△", KeyEvent.KEYCODE_BUTTON_Y),
        Key('7', "○", KeyEvent.KEYCODE_BUTTON_B),
        Key('8', "×", KeyEvent.KEYCODE_BUTTON_A),
        Key('9', "R1", KeyEvent.KEYCODE_BUTTON_R1),
        Key('0', "L1", KeyEvent.KEYCODE_BUTTON_L1),
    )
    fun digit(code: Int): Char? = keys.firstOrNull { it.code == code }?.digit
    fun isController(eventSource: Int, deviceSources: Int): Boolean =
        SystemInput.gameController(eventSource) || SystemInput.gameController(deviceSources)
}
