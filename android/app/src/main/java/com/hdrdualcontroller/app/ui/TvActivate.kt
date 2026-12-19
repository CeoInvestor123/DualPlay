// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui

import android.view.KeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/** True for TV remote Center/OK and keyboard Enter, including the numpad variant. */
internal fun isTvConfirmKey(keyCode: Int): Boolean =
	keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
		keyCode == KeyEvent.KEYCODE_ENTER ||
		keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER

/**
 * Touch click plus a dedicated Center/OK handler. Previewing the confirm key
 * keeps Compose [clickable] from also firing and double-toggling switches.
 */
fun Modifier.tvActivate(enabled: Boolean = true, onClick: () -> Unit): Modifier =
	this
		.tvConfirm(enabled, onClick)
		.clickable(enabled = enabled, onClick = onClick)

/**
 * TV remote Center/OK without adding a second clickable. Use on Buttons that
 * already handle touch, so Pocket TV Center actually runs the action.
 */
fun Modifier.tvConfirm(enabled: Boolean = true, onClick: () -> Unit): Modifier =
	this.onPreviewKeyEvent { event ->
		if(!enabled || !isTvConfirmKey(event.key.nativeKeyCode)) return@onPreviewKeyEvent false
		if(event.type == KeyEventType.KeyUp) onClick()
		true
	}
