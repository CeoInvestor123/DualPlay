package com.hdrdualcontroller.app.stream

import android.view.KeyEvent
import org.junit.Assert.*
import org.junit.Test

class StreamPanelKeysTest {
    @Test fun onlyConnectedOptionsCaptureControllerNavigation() {
        assertTrue(StreamPanelKeys.enabled(true, true, false, false, false, true))
        assertFalse(StreamPanelKeys.enabled(true, false, false, false, false, true))
        assertFalse(StreamPanelKeys.enabled(true, true, true, false, false, true))
        assertFalse(StreamPanelKeys.enabled(true, true, false, true, false, true))
        assertFalse(StreamPanelKeys.enabled(true, true, false, false, true, true))
        assertFalse(StreamPanelKeys.enabled(true, true, false, false, false, false))
        assertFalse(StreamPanelKeys.enabled(false, true, false, false, false, true))
    }
    @Test fun onlyCrossAndCircleBecomeLocalConfirmAndBack() {
        assertEquals(StreamPanelKeys.Action.CONFIRM, StreamPanelKeys.action(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(StreamPanelKeys.Action.BACK, StreamPanelKeys.action(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(StreamPanelKeys.Action.PASS, StreamPanelKeys.action(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(StreamPanelKeys.Action.PASS, StreamPanelKeys.action(KeyEvent.KEYCODE_BUTTON_START))
    }
    @Test fun stickDirectionNeedsMeaningfulDeflection() {
        assertEquals(KeyEvent.KEYCODE_UNKNOWN, StreamPanelKeys.stickDirection(.2f, -.3f))
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, StreamPanelKeys.stickDirection(.2f, -.8f))
        assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT, StreamPanelKeys.stickDirection(.9f, .7f))
        assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, StreamPanelKeys.stickDirection(-.9f, 0f))
        assertEquals(KeyEvent.KEYCODE_DPAD_DOWN, StreamPanelKeys.stickDirection(0f, .9f))
    }
}
