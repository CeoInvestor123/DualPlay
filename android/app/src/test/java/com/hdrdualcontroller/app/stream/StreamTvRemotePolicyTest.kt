// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import android.view.InputDevice
import android.view.KeyEvent
import com.hdrdualcontroller.app.input.SystemInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamTvRemotePolicyTest {
	private fun confirm(
		tvRemote: Boolean = true,
		gameplay: Boolean = true,
		panelOpen: Boolean = false,
		mappingOpen: Boolean = false,
		lightbarOpen: Boolean = false,
		keyCode: Int = KeyEvent.KEYCODE_DPAD_CENTER,
		actionDown: Boolean = true,
		repeatCount: Int = 0,
		openingPressHeld: Boolean = false
	) = StreamTvRemotePolicy.onConfirmKey(
		tvRemote, gameplay, panelOpen, mappingOpen, lightbarOpen,
		keyCode, actionDown, repeatCount, openingPressHeld)

	@Test fun remoteCenterAndEnterOpenOptionsOnlyWhenThePanelIsClosed() {
		assertEquals(StreamTvRemotePolicy.Decision.OPEN_OPTIONS, confirm())
		assertEquals(StreamTvRemotePolicy.Decision.OPEN_OPTIONS, confirm(keyCode = KeyEvent.KEYCODE_ENTER))
		assertEquals(StreamTvRemotePolicy.Decision.PASS_THROUGH, confirm(panelOpen = true))
		assertEquals(StreamTvRemotePolicy.Decision.PASS_THROUGH, confirm(panelOpen = true, keyCode = KeyEvent.KEYCODE_ENTER))
		assertEquals(StreamTvRemotePolicy.Decision.PASS_THROUGH, confirm(mappingOpen = true))
		assertEquals(StreamTvRemotePolicy.Decision.PASS_THROUGH, confirm(lightbarOpen = true))
		assertEquals(StreamTvRemotePolicy.Decision.PASS_THROUGH, confirm(gameplay = false))
	}

	@Test fun openingPressUpIsConsumedSoItCannotClickDone() {
		assertEquals(StreamTvRemotePolicy.Decision.CONSUME, confirm(actionDown = false, openingPressHeld = true, panelOpen = true))
		assertEquals(StreamTvRemotePolicy.Decision.CONSUME, confirm(repeatCount = 1))
		assertEquals(StreamTvRemotePolicy.Decision.PASS_THROUGH, confirm(panelOpen = true, actionDown = false, openingPressHeld = false))
	}

	@Test fun gamepadConfirmIsNeverTreatedAsATvRemote() {
		assertFalse(SystemInput.isTvRemoteNavigation(
			KeyEvent.KEYCODE_DPAD_CENTER, InputDevice.SOURCE_GAMEPAD, InputDevice.SOURCE_GAMEPAD))
		assertFalse(SystemInput.isTvRemoteNavigation(
			KeyEvent.KEYCODE_ENTER, InputDevice.SOURCE_DPAD, InputDevice.SOURCE_DPAD or InputDevice.SOURCE_GAMEPAD))
		assertTrue(SystemInput.isTvRemoteNavigation(
			KeyEvent.KEYCODE_DPAD_CENTER, InputDevice.SOURCE_DPAD, InputDevice.SOURCE_KEYBOARD))
		assertEquals(StreamTvRemotePolicy.Decision.NOT_HANDLED, confirm(tvRemote = false))
		assertEquals(StreamTvRemotePolicy.Decision.NOT_HANDLED, confirm(tvRemote = false, panelOpen = true))
	}

	@Test fun menuStillTogglesOptionsAndBackStillGoesToTheDisconnectPolicy() {
		assertEquals(StreamTvRemotePolicy.Decision.TOGGLE_OPTIONS, StreamTvRemotePolicy.onMenu(
			true, true, false, false, KeyEvent.KEYCODE_MENU, true, 0))
		assertEquals(StreamTvRemotePolicy.Decision.TOGGLE_OPTIONS, StreamTvRemotePolicy.onMenu(
			true, true, false, false, KeyEvent.KEYCODE_MENU, true, 0))
		assertEquals(StreamTvRemotePolicy.Decision.PASS_THROUGH, StreamTvRemotePolicy.onMenu(
			true, true, true, false, KeyEvent.KEYCODE_MENU, true, 0))
		assertEquals(StreamTvRemotePolicy.Decision.NOT_HANDLED, StreamTvRemotePolicy.onMenu(
			false, true, false, false, KeyEvent.KEYCODE_MENU, true, 0))
		assertEquals(StreamTvRemotePolicy.Decision.HANDLE_BACK, StreamTvRemotePolicy.onBack(
			true, true, KeyEvent.KEYCODE_BACK, true, 0))
		assertEquals(StreamBackPolicy.Result.CLOSE_OVERLAY, StreamBackPolicy.onBack(false, true, 0L, 1000L))
		assertEquals(StreamBackPolicy.Result.ARM, StreamBackPolicy.onBack(false, false, 0L, 5000L))
		assertEquals(StreamBackPolicy.Result.EXIT, StreamBackPolicy.onBack(false, false, 5000L, 6500L))
	}
}
