package com.hdrdualcontroller.app.session

import com.hdrdualcontroller.app.lib.ControllerState
import org.junit.Assert.*
import org.junit.Test

class HidReleaseReconciliationTest {
    @Test fun hidReleaseCorrectsStuckSticksAndBothTriggerSources() {
        val held = ControllerState(leftX = 16000, rightY = -14000, r2State = 255U)
        val motion = held.copy()
        val key = ControllerState(r2State = 255U)
        val result = HidReleaseReconciliation.apply(held, ControllerState(), motion, key, 100, 100, 101)
        assertTrue(result.motion)
        assertTrue(result.keys)
        assertEquals(0, motion.leftX.toInt())
        assertEquals(0, motion.rightY.toInt())
        assertEquals(0, motion.r2State.toInt())
        assertEquals(0, key.r2State.toInt())
    }

    @Test fun oldHidSnapshotCannotEraseNewerAndroidPress() {
        val held = ControllerState(leftX = 16000, r2State = 200U)
        val motion = held.copy()
        val key = held.copy()
        val result = HidReleaseReconciliation.apply(held, ControllerState(), motion, key, 202, 202, 201)
        assertFalse(result.motion)
        assertFalse(result.keys)
        assertEquals(16000, motion.leftX.toInt())
        assertEquals(200, key.r2State.toInt())
    }

    @Test fun neutralHeartbeatAfterReadGapReleasesStaleMotion() {
        val motion = ControllerState(rightX = -15000, r2State = 255U)
        val key = ControllerState(r2State = 255U)
        val result = HidReleaseReconciliation.apply(null, ControllerState(), motion, key, 100, 100, 201)
        assertTrue(result.motion && result.keys)
        assertEquals(0, motion.rightX.toInt())
        assertEquals(0, key.r2State.toInt())
    }
}
