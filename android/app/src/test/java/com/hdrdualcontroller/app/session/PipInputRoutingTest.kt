package com.hdrdualcontroller.app.session

import org.junit.Assert.*
import org.junit.Test

class PipInputRoutingTest {
    @Test fun expansionKeepsHidUntilRealControllerEvent() {
        val route = PipInputRouting()
        assertFalse(route.feedHid)
        route.enterPip()
        assertTrue(route.feedHid)
        assertTrue(route.inPip)
        assertFalse(route.confirmAndroidEvent())
        assertTrue(route.beginReturn())
        assertFalse(route.inPip)
        assertTrue(route.returning)
        assertTrue(route.feedHid)
        assertFalse(route.beginReturn()) // duplicate lifecycle callback
        assertTrue(route.confirmAndroidEvent())
        assertFalse(route.feedHid)
        assertFalse(route.confirmAndroidEvent())
    }

    @Test fun reenterAndPauseClearTheOldHandoff() {
        val route = PipInputRouting()
        route.enterPip()
        route.beginReturn()
        route.enterPip()
        assertTrue(route.feedHid)
        assertFalse(route.returning)
        assertFalse(route.confirmAndroidEvent())
        route.beginReturn()
        route.reset()
        assertFalse(route.feedHid)
        assertFalse(route.returning)
        assertFalse(route.beginReturn())
    }
}
