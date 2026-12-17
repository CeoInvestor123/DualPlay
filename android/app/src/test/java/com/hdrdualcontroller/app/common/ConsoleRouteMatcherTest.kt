// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.common

import org.junit.Assert.assertEquals
import org.junit.Test

class ConsoleRouteMatcherTest {
    private fun local(name: String?, id: String, registered: Boolean = true, ps5: Boolean = true) =
        ConsoleRouteMatcher.Local(name, ps5, id, registered)
    private fun remote(name: String?, synthetic: Boolean = false, enabled: Boolean = true, ps5: Boolean = true) =
        ConsoleRouteMatcher.Remote(name, ps5, synthetic, enabled)

    @Test fun uniqueNamePairsFirstRegisteredAlias() {
        assertEquals(mapOf(0 to 0), ConsoleRouteMatcher.match(
            listOf(local(" Living Room ", "mac"), local("living room", "mac")),
            listOf(remote("LIVING ROOM"))))
    }
    @Test fun ambiguityNeverHidesRemote() {
        assertEquals(emptyMap<Int, Int>(), ConsoleRouteMatcher.match(
            listOf(local("PS5", "a"), local("PS5", "b")), listOf(remote("PS5"))))
        assertEquals(emptyMap<Int, Int>(), ConsoleRouteMatcher.match(
            listOf(local("PS5", "a")), listOf(remote("PS5"), remote("PS5"))))
    }
    @Test fun uncertainOrUnavailableRoutesRemainSeparate() {
        assertEquals(emptyMap<Int, Int>(), ConsoleRouteMatcher.match(
            listOf(local("PS4", "a", ps5 = false), local("PS5", "b", registered = false), local(null, "c")),
            listOf(remote("PS4", synthetic = true, ps5 = false), remote("PS5"), remote(null))))
        assertEquals(emptyMap<Int, Int>(), ConsoleRouteMatcher.match(
            listOf(local("PS5", "a")), listOf(remote("PS5", enabled = false))))
    }
}
