// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import android.view.KeyEvent

/**
 * Android TV remote keys during a live stream. Gamepad / DualSense sources never
 * enter this path: [com.hdrdualcontroller.app.input.SystemInput.isTvRemoteNavigation]
 * already rejects SOURCE_GAMEPAD and SOURCE_JOYSTICK.
 */
internal object StreamTvRemotePolicy {
	enum class Decision {
		NOT_HANDLED,
		OPEN_OPTIONS,
		TOGGLE_OPTIONS,
		HANDLE_BACK,
		CONSUME,
		PASS_THROUGH
	}

	fun isConfirmKey(keyCode: Int) =
		keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER

	/**
	 * Center/OK opens Options only while the panel is closed. Once the panel is
	 * open, Center/OK must reach Compose so Mini / Status / Size / Corner work.
	 * [openingPressHeld] swallows the matching UP (and repeats) of the press that
	 * opened the panel, so that UP cannot click Done.
	 */
	fun onConfirmKey(
		tvRemote: Boolean,
		gameplay: Boolean,
		panelOpen: Boolean,
		mappingOpen: Boolean,
		lightbarOpen: Boolean,
		keyCode: Int,
		actionDown: Boolean,
		repeatCount: Int,
		openingPressHeld: Boolean
	): Decision {
		if(!tvRemote || !isConfirmKey(keyCode)) return Decision.NOT_HANDLED
		if(openingPressHeld) return Decision.CONSUME
		if(!gameplay || mappingOpen || lightbarOpen || panelOpen) return Decision.PASS_THROUGH
		if(actionDown && repeatCount == 0) return Decision.OPEN_OPTIONS
		return Decision.CONSUME
	}

	fun onMenu(
		tvRemote: Boolean,
		gameplay: Boolean,
		mappingOpen: Boolean,
		lightbarOpen: Boolean,
		keyCode: Int,
		actionDown: Boolean,
		repeatCount: Int
	): Decision {
		if(!tvRemote || keyCode != KeyEvent.KEYCODE_MENU) return Decision.NOT_HANDLED
		if(!gameplay || mappingOpen || lightbarOpen) return Decision.PASS_THROUGH
		if(actionDown && repeatCount == 0) return Decision.TOGGLE_OPTIONS
		return Decision.CONSUME
	}

	fun onBack(
		tvRemote: Boolean,
		gameplay: Boolean,
		keyCode: Int,
		actionDown: Boolean,
		repeatCount: Int
	): Decision {
		if(!tvRemote || keyCode != KeyEvent.KEYCODE_BACK) return Decision.NOT_HANDLED
		if(!gameplay) return Decision.PASS_THROUGH
		if(actionDown && repeatCount == 0) return Decision.HANDLE_BACK
		return Decision.CONSUME
	}
}
