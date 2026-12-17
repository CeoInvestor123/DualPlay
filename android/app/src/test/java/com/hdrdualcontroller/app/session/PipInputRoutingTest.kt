package com.hdrdualcontroller.app.session

import org.junit.Assert.*
import org.junit.Test

class PipInputRoutingTest {
    @Test fun pipAndReturnDoNotFeedBackgroundAndroidInput() {
        val route = PipInputRouting()
        assertFalse(route.allowsGameplay)
        assertTrue(route.setWindowActive(true))
        assertTrue(route.feedHid)
        assertTrue(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        route.enterPip()
        assertTrue(route.inPip)
        assertFalse(route.feedHid)
        assertFalse(route.allowsGameplay)
        assertFalse(route.setWindowActive(true))
        assertFalse(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        assertTrue(route.beginReturn())
        assertFalse(route.inPip)
        assertTrue(route.returning)
        assertFalse(route.feedHid)
        assertFalse(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        assertFalse(route.beginReturn())
        assertTrue(route.setWindowActive(true))
        assertTrue(route.feedHid)
        assertTrue(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        assertFalse(route.feedHid)
        assertTrue(route.allowsGameplay)
    }

    @Test fun startupBridgeAndForegroundLoss() {
        val route = PipInputRouting()
        assertTrue(route.beginStartup())
        assertFalse(route.feedHid)
        assertFalse(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        assertTrue(route.setWindowActive(true))
        assertTrue(route.feedHid)
        assertFalse(route.beginStartup())
        assertTrue(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        assertFalse(route.feedHid)
        assertTrue(route.setWindowActive(false))
        assertFalse(route.allowsGameplay)
        assertFalse(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        assertTrue(route.setWindowActive(true))
        assertTrue(route.feedHid)
        assertTrue(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
    }

    @Test fun rapidReentryAndDuplicateCallbacksAreSafe() {
        val route = PipInputRouting()
        route.enterPip()
        route.beginReturn()
        route.enterPip()
        assertFalse(route.feedHid)
        assertFalse(route.returning)
        assertFalse(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        route.beginReturn()
        route.setWindowActive(true)
        route.setWindowActive(false)
        assertFalse(route.feedHid)
        assertFalse(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        route.setWindowActive(true)
        assertTrue(route.feedHid)
        assertFalse(route.setWindowActive(true))
        assertTrue(route.confirmAndroidEvent(PipInputRouting.Event.KEY, false))
        route.reset()
        assertFalse(route.feedHid)
        assertFalse(route.beginReturn())
    }
    @Test fun dualSenseButtonDoesNotProveAnalogRecovery() {
        val route = PipInputRouting()
        route.enterPip()
        route.beginReturn()
        route.setWindowActive(true)
        assertTrue(route.needsHidKeys)
        assertTrue(route.needsHidMotion)
        assertTrue(route.confirmAndroidEvent(PipInputRouting.Event.KEY, true))
        assertFalse(route.needsHidKeys)
        assertTrue(route.needsHidMotion)
        assertTrue(route.feedHid)
        assertFalse(route.confirmAndroidEvent(PipInputRouting.Event.KEY, true))
        assertTrue(route.confirmAndroidEvent(PipInputRouting.Event.MOTION, true))
        assertFalse(route.feedHid)
    }

    @Test fun focusLossClearsPartialProofAndBlocksLateEvents() {
        val route = PipInputRouting()
        route.setWindowActive(true)
        route.confirmAndroidEvent(PipInputRouting.Event.MOTION, true)
        assertTrue(route.needsHidKeys)
        assertFalse(route.needsHidMotion)
        route.setWindowActive(false)
        assertFalse(route.confirmAndroidEvent(PipInputRouting.Event.KEY, true))
        assertFalse(route.feedHid)
        route.setWindowActive(true)
        assertTrue(route.needsHidKeys)
        assertTrue(route.needsHidMotion)
        route.reset()
        assertFalse(route.allowsGameplay)
    }
    @Test fun foregroundNeedsLifecycleModeAndPhoneFocusToAgree() {
        assertTrue(PipInputRouting.ownsForeground(true, true, false, false, true, false))
        assertFalse(PipInputRouting.ownsForeground(true, true, true, false, true, false))
        assertFalse(PipInputRouting.ownsForeground(true, false, false, false, true, false))
        assertFalse(PipInputRouting.ownsForeground(false, true, false, false, true, false))
        assertFalse(PipInputRouting.ownsForeground(true, true, false, false, false, false))
        assertTrue(PipInputRouting.ownsForeground(true, true, false, false, false, true))
    }

    @Test fun homeGateIgnoresStaleActivityCleanup() {
        val gate = PipHomeInputGate()
        val first = Any()
        val second = Any()
        assertFalse(gate.active)
        gate.update(first, true)
        assertTrue(gate.active)
        gate.update(second, true)
        gate.update(first, false)
        assertTrue(gate.active)
        gate.update(second, false)
        assertFalse(gate.active)
    }
}
