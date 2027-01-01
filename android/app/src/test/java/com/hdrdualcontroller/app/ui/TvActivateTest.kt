package com.hdrdualcontroller.app.ui

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvActivateTest {
	@Test fun centerAndEnterActivateTvRows() {
		assertTrue(isTvConfirmKey(KeyEvent.KEYCODE_DPAD_CENTER))
		assertTrue(isTvConfirmKey(KeyEvent.KEYCODE_ENTER))
		assertTrue(isTvConfirmKey(KeyEvent.KEYCODE_NUMPAD_ENTER))
		assertTrue(isTvConfirmKey(KeyEvent.KEYCODE_BUTTON_A))
		assertFalse(isTvConfirmKey(KeyEvent.KEYCODE_BUTTON_B))
		assertFalse(isTvConfirmKey(KeyEvent.KEYCODE_DPAD_LEFT))
		assertFalse(isTvConfirmKey(KeyEvent.KEYCODE_BACK))
	}
}
