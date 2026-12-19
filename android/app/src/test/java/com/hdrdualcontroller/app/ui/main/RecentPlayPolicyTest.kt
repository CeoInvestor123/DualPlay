package com.hdrdualcontroller.app.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecentPlayPolicyTest {
    private val cave = RecentPlayRoute("lan:1", "Bat-Cave", true, true)
    private val den = RecentPlayRoute("psn:2", "Cat-Den", false, true)
    private val blue = RecentPlayRoute("psn:3", "BLUE-LOCK", false, true)
    private val routes = listOf(cave, den, blue)

    @Test fun tapUsesTheCardsChosenConsoleNumber() {
        assertEquals(den, RecentPlayPolicy.resolve(true, "Bat-Cave", "psn:2", routes))
        assertEquals(blue, RecentPlayPolicy.resolve(true, "Cat-Den", "psn:3", routes))
    }

    @Test fun tapFallsBackToLastPlayedConsoleThenLocalReachability() {
        assertEquals(cave, RecentPlayPolicy.resolve(true, "Bat-Cave", null, routes))
        assertEquals(den, RecentPlayPolicy.resolve(true, "Cat-Den", null, routes))
        assertEquals(cave, RecentPlayPolicy.resolve(true, "", null, routes))
    }

    @Test fun ps5TitlesSkipPs4OnlyRoutesAndMissingPreferenceDoesNotDeadTap() {
        val ps4 = RecentPlayRoute("lan:ps4", "Old-Box", true, false)
        assertEquals(cave, RecentPlayPolicy.resolve(true, "Old-Box", "lan:ps4", listOf(ps4, cave)))
        assertNull(RecentPlayPolicy.resolve(true, "Old-Box", null, listOf(ps4)))
        assertEquals(cave, RecentPlayPolicy.resolve(false, "", "missing", listOf(cave)))
    }
}
