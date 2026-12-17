package com.hdrdualcontroller.app.session

import org.junit.Assert.*
import org.junit.Test

class PipInputRoutingTest {
    @Test fun pipAndReturnDoNotFeedBackgroundAndroidInput() {
        val route = PipInputRouting()
        assertFalse(route.allowsGameplay)
        assertTrue(route.setWindowActive(true))
        assertTrue(route.feedHid)
        assertTrue(route.confirmAndroidEvent())
        route.enterPip()
        assertTrue(route.inPip)
        assertFalse(route.feedHid)
        assertFalse(route.allowsGameplay)
        assertFalse(route.setWindowActive(true))
        assertFalse(route.confirmAndroidEvent())
        assertTrue(route.beginReturn())
        assertFalse(route.inPip)
        assertTrue(route.returning)
        assertFalse(route.feedHid)
        assertFalse(route.confirmAndroidEvent())
        assertFalse(route.beginReturn())
        assertTrue(route.setWindowActive(true))
        assertTrue(route.feedHid)
        assertTrue(route.confirmAndroidEvent())
        assertFalse(route.feedHid)
        assertTrue(route.allowsGameplay)
    }

    @Test fun startupBridgeAndForegroundLoss() {
        val route = PipInputRouting()
        assertTrue(route.beginStartup())
        assertFalse(route.feedHid)
        assertFalse(route.confirmAndroidEvent())
        assertTrue(route.setWindowActive(true))
        assertTrue(route.feedHid)
        assertFalse(route.beginStartup())
        assertTrue(route.confirmAndroidEvent())
        assertFalse(route.feedHid)
        assertTrue(route.setWindowActive(false))
        assertFalse(route.allowsGameplay)
        assertFalse(route.confirmAndroidEvent())
        assertTrue(route.setWindowActive(true))
        assertTrue(route.feedHid)
        assertTrue(route.confirmAndroidEvent())
    }

    @Test fun rapidReentryAndDuplicateCallbacksAreSafe() {
        val route = PipInputRouting()
        route.enterPip()
        route.beginReturn()
        route.enterPip()
        assertFalse(route.feedHid)
        assertFalse(route.returning)
        assertFalse(route.confirmAndroidEvent())
        route.beginReturn()
        route.setWindowActive(true)
        route.setWindowActive(false)
        assertFalse(route.feedHid)
        assertFalse(route.confirmAndroidEvent())
        route.setWindowActive(true)
        assertTrue(route.feedHid)
        assertFalse(route.setWindowActive(true))
        assertTrue(route.confirmAndroidEvent())
        route.reset()
        assertFalse(route.feedHid)
        assertFalse(route.beginReturn())
    }
}
