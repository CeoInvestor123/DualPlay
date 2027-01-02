// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

import com.hdrdualcontroller.app.lib.ControllerState

/** A menu-held control is neutral until that particular control is released, not until all controls are idle.
 * Separate instances for Android motion and raw HID prevent one source releasing another's latch. */
internal class MenuReleaseGate {
    private var buttons = 0U
    private var left = false
    private var right = false
    private var l2 = false
    private var r2 = false
    private fun moving(x: Short, y: Short) =
        kotlin.math.abs(x.toInt()) > 8000 || kotlin.math.abs(y.toInt()) > 8000
    fun capture(state: ControllerState?) {
        buttons = state?.buttons ?: 0U
        left = state?.let { moving(it.leftX, it.leftY) } ?: false
        right = state?.let { moving(it.rightX, it.rightY) } ?: false
        l2 = (state?.l2State?.toInt() ?: 0) > 8
        r2 = (state?.r2State?.toInt() ?: 0) > 8
    }
    fun filter(state: ControllerState): ControllerState {
        if(buttons == 0U && !left && !right && !l2 && !r2) return state
        buttons = buttons and state.buttons
        left = left && moving(state.leftX, state.leftY)
        right = right && moving(state.rightX, state.rightY)
        l2 = l2 && state.l2State.toInt() > 8
        r2 = r2 && state.r2State.toInt() > 8
        return state.copy(buttons = state.buttons and buttons.inv(),
            leftX = if(left) 0 else state.leftX, leftY = if(left) 0 else state.leftY,
            rightX = if(right) 0 else state.rightX, rightY = if(right) 0 else state.rightY,
            l2State = if(l2) 0U else state.l2State, r2State = if(r2) 0U else state.r2State)
    }
}
