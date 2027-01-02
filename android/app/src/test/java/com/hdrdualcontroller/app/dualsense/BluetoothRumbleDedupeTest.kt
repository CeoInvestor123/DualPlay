package com.hdrdualcontroller.app.dualsense
import org.junit.Assert.*
import org.junit.Test
class BluetoothRumbleDedupeTest {
    @Test fun preservesChangesStopsAndReconnectWithoutRefresh() {
        val d = BluetoothRumbleDedupe()
        assertFalse(d.duplicate(30, 50, 10))
        d.record(30, 50, 10)
        assertTrue(d.duplicate(30, 50, 20))
        assertFalse(d.duplicate(31, 50, 20))
        assertFalse(d.duplicate(0, 0, 20))
        assertTrue(d.duplicate(30, 50, 42))
        assertTrue(d.duplicate(30, 50, 110000))
        assertFalse(d.duplicate(null, null, 20))
        d.reset()
        assertFalse(d.duplicate(30, 50, 20))
    }
    @Test fun motorCapDoesNotApplyToTriggerOnlyOrOtherRoutes() {
        val next = BluetoothMotorCadence.nextDeadline(100)
        org.junit.Assert.assertEquals(116L, next)
        org.junit.Assert.assertTrue(BluetoothMotorCadence.deferMotor(true, true, 115, next))
        org.junit.Assert.assertFalse(BluetoothMotorCadence.deferMotor(true, true, 116, next))
        org.junit.Assert.assertFalse(BluetoothMotorCadence.deferMotor(true, false, 101, next))
        org.junit.Assert.assertFalse(BluetoothMotorCadence.deferMotor(false, true, 101, next))
    }
}
