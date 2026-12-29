package com.hdrdualcontroller.app.dualsense

import android.view.KeyEvent
import com.hdrdualcontroller.app.input.MapSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeFnShortcutsTest
{
	@Test fun fnIsRequiredBeforeAShortcutCanFire()
	{
		assertFalse(EdgeFnShortcuts.fnHeld(0))
		assertTrue(EdgeFnShortcuts.fnHeld(MapSource.EDGE_LEFT_FN.polledBit))
		val shortcuts = mapOf("fn_options" to EdgeFnShortcuts.Action.OVERLAY)
		assertEquals(EdgeFnShortcuts.Action.OVERLAY, EdgeFnShortcuts.actionFor(KeyEvent.KEYCODE_BUTTON_START, shortcuts))
		assertNull(EdgeFnShortcuts.actionFor(KeyEvent.KEYCODE_BUTTON_A, shortcuts))
	}
}
