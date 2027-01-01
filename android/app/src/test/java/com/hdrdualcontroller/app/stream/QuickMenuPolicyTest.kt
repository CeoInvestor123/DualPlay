package com.hdrdualcontroller.app.stream

import org.junit.Assert.*
import org.junit.Test

class QuickMenuPolicyTest {
    @Test fun connectedGameplayCanOpenMenu() {
        assertTrue(QuickMenuPolicy.canToggle(true, false, false, false, false))
    }

    @Test fun cannotOverrideAuthenticationOrOtherModalScreens() {
        assertFalse(QuickMenuPolicy.canToggle(false, false, false, false, false))
        assertFalse(QuickMenuPolicy.canToggle(true, true, false, false, false))
        assertFalse(QuickMenuPolicy.canToggle(true, false, true, false, false))
        assertFalse(QuickMenuPolicy.canToggle(true, false, false, true, false))
        assertFalse(QuickMenuPolicy.canToggle(true, false, false, false, true))
    }

    @Test fun muteIsOnlyReservedWhenOptedIn() {
        val mute = 4
        assertEquals(13, QuickMenuPolicy.gameplayBits(13, mute, false))
        assertEquals(9, QuickMenuPolicy.gameplayBits(13, mute, true))
        assertEquals(0, QuickMenuPolicy.gameplayBits(mute, mute, true))
    }
}
