package com.hdrdualcontroller.app.dualsense
import org.junit.Assert.*
import org.junit.Test
class BluetoothRumbleDedupeTest {
    @Test fun preservesChangesStopsRefreshAndReconnect() {
        val d = BluetoothRumbleDedupe()
        assertFalse(d.duplicate(30, 50, 10))
        d.record(30, 50, 10)
        assertTrue(d.duplicate(30, 50, 20))
        assertFalse(d.duplicate(31, 50, 20))
        assertFalse(d.duplicate(0, 0, 20))
        assertFalse(d.duplicate(30, 50, 110))
        assertFalse(d.duplicate(null, null, 20))
        d.reset()
        assertFalse(d.duplicate(30, 50, 20))
    }
}
