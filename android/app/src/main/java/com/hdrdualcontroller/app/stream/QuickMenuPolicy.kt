// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.stream

/** Local controls must never take over PIN or auto-pause screens. */
internal object QuickMenuPolicy {
    fun canToggle(connected: Boolean, paused: Boolean, mapping: Boolean,
                  lightbar: Boolean, report: Boolean): Boolean =
        connected && !paused && !mapping && !lightbar && !report

    /** Opt-in Mute shortcut consumes its polled bit even if previously mapped in-game. */
    fun gameplayBits(bits: Int, muteMask: Int, muteShortcut: Boolean): Int =
        if(muteShortcut) bits and muteMask.inv() else bits
}
