// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui

import android.view.KeyEvent
import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/** True for remote Center/OK, keyboard Enter and a controller’s Cross/A button. */
internal fun isTvConfirmKey(keyCode: Int): Boolean =
	keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
		keyCode == KeyEvent.KEYCODE_ENTER ||
		keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER ||
		keyCode == KeyEvent.KEYCODE_BUTTON_A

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
fun Modifier.tvConfirm(enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
	val television = rememberTelevision()
	// Material buttons normally become focusable only in keyboard input mode.
	// A TV can have a touch/mouse input mode left over from another device; an
	// explicit D-pad focus target must still accept focus. Keep phone behavior
	// unchanged, and never make a disabled action focusable.
	val focus = if(television) Modifier.focusProperties { canFocus = enabled } else Modifier
	focus.onPreviewKeyEvent { event ->
		val keyCode = event.key.nativeKeyCode
		if(!enabled || !isTvConfirmKey(keyCode) ||
			(!television && keyCode == KeyEvent.KEYCODE_BUTTON_A)) return@onPreviewKeyEvent false
		if(event.type == KeyEventType.KeyUp) onClick()
		true
	}
}
