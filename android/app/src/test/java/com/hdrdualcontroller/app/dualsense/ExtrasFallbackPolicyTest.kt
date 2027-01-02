package com.hdrdualcontroller.app.dualsense

import com.hdrdualcontroller.app.input.ControllerProfile
import com.hdrdualcontroller.app.input.MapSource
import com.hdrdualcontroller.app.input.PsButton
import com.hdrdualcontroller.app.lib.ControllerState
import org.junit.Assert.*
import org.junit.Test

class ExtrasFallbackPolicyTest {
    @Test fun btWaitsForPassiveThenRequestsAtFiveHzAndBacksOffOnLiveInput() {
        val policy = ExtrasFallbackPolicy()
        policy.selectTransport("Bluetooth", 0)
        assertFalse(policy.requestDue(999))
        assertTrue(policy.requestDue(1000))
        assertFalse(policy.requestDue(1199))
        assertTrue(policy.requestDue(1200))
        policy.notePassive(1250)
        assertFalse(policy.requestDue(2249))
        assertTrue(policy.requestDue(2250))
        policy.selectTransport("USB", 2300)
        assertTrue(policy.requestDue(2300))
        assertFalse(policy.requestDue(2499))
        assertTrue(policy.requestDue(2500))
    }

    @Test fun requestedHeadsetDoesNotReplaceBatterySource() {
        val report = DualSenseStatusParser.Status(0x31, 8, 85,
            DualSenseStatusParser.Charge.CHARGING, true, true, 0x18, 3)
        val unknown = ExtrasFallbackPolicy.headsetOnly(report, null)!!
        assertNull(unknown.batteryPercent)
        assertFalse(unknown.charging)
        assertTrue(unknown.headphonesPlugged)
        assertTrue(unknown.micPlugged)
        val prior = report.copy(batteryLevel = 4, batteryPercent = 45,
            charge = DualSenseStatusParser.Charge.DISCHARGING, headphonesPlugged = false)
        val updated = ExtrasFallbackPolicy.headsetOnly(report, prior)!!
        assertEquals(45, updated.batteryPercent)
        assertFalse(updated.charging)
        assertTrue(updated.headphonesPlugged)
    }

    @Test fun btAndUsbFallbackBitsReachMappedStateWithoutReplacingAndroidInput() {
        for(id in listOf(DualSenseEdge.REPORT_BT, DualSenseEdge.REPORT_USB)) {
            val policy = ExtrasFallbackPolicy()
            policy.selectTransport(if(id == DualSenseEdge.REPORT_BT) "Bluetooth" else "USB", 0)
            assertTrue(policy.requestDue(1000))
            val report = ByteArray(if(id == DualSenseEdge.REPORT_BT) 78 else 64)
            report[0] = id.toByte()
            val c = if(id == DualSenseEdge.REPORT_BT) 2 else 1
            report[c] = 255.toByte() // conflicting stick and trigger values
            report[c + 4] = 255.toByte()
            report[c + 7] = 0x88.toByte() // triangle; must never be fed to gameplay
            report[c + 9] = 0xF7.toByte() // four extras, mute, PS, touchpad
            val bits = ExtrasFallbackPolicy.buttons(report, id)!!
            assertEquals(0xF4, bits)
            val profile = ControllerProfile()
                .withTarget(MapSource.EDGE_LEFT_BACK, PsButton.L1)
                .withTarget(MapSource.EDGE_LEFT_FN, PsButton.R1)
                .withTarget(MapSource.EDGE_RIGHT_BACK, PsButton.L3)
                .withTarget(MapSource.EDGE_RIGHT_FN, PsButton.R3)
            val android = ControllerState(buttons = ControllerState.BUTTON_CROSS,
                leftX = 1234, rightY = -2345, l2State = 42u, r2State = 77u)
            val mapped = profile.remap(android, bits)
            assertEquals(ControllerState.BUTTON_CROSS or ControllerState.BUTTON_L1 or
                ControllerState.BUTTON_R1 or ControllerState.BUTTON_L3 or ControllerState.BUTTON_R3, mapped.buttons)
            assertEquals(android.leftX, mapped.leftX)
            assertEquals(android.rightY, mapped.rightY)
            assertEquals(android.l2State, mapped.l2State)
            assertEquals(android.r2State, mapped.r2State)
            report[c + 9] = 0
            val released = profile.remap(android, ExtrasFallbackPolicy.buttons(report, id)!!)
            assertEquals(android.buttons, released.buttons)
            assertEquals(android.leftX, released.leftX)
            assertEquals(android.l2State, released.l2State)
        }
    }
}
