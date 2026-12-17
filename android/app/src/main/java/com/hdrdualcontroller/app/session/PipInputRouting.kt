// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

/** Input belongs to the focused full-screen activity, never to a background PiP window.
 * Keep the proven HID startup bridge until real Android input arrives *after* focus returns.
 */
internal class PipInputRouting {
    private enum class Phase { FULLSCREEN, STARTING, PIP, WAITING_FOCUS, RETURNING }
    @Volatile private var phase = Phase.FULLSCREEN
    @Volatile private var foreground = false

    val inPip: Boolean get() = phase == Phase.PIP
    val windowActive: Boolean get() = foreground
    val allowsGameplay: Boolean get() = foreground && phase != Phase.PIP && phase != Phase.WAITING_FOCUS
    val feedHid: Boolean get() = allowsGameplay && (phase == Phase.STARTING || phase == Phase.RETURNING)
    val returning: Boolean get() = phase == Phase.WAITING_FOCUS || phase == Phase.RETURNING

    @Synchronized fun setWindowActive(active: Boolean): Boolean {
        val next = active && phase != Phase.PIP
        if (foreground == next) return false
        foreground = next
        if (next) {
            if (phase == Phase.WAITING_FOCUS) phase = Phase.RETURNING
            else if (phase == Phase.FULLSCREEN) phase = Phase.STARTING
        }
        return true
    }

    @Synchronized fun beginStartup(): Boolean {
        if (phase != Phase.FULLSCREEN) return false
        phase = Phase.STARTING
        return true
    }

    @Synchronized fun enterPip() {
        foreground = false
        phase = Phase.PIP
    }

    @Synchronized fun beginReturn(): Boolean {
        if (phase != Phase.PIP) return false
        foreground = false
        phase = Phase.WAITING_FOCUS
        return true
    }

    @Synchronized fun confirmAndroidEvent(): Boolean {
        if (!allowsGameplay || (phase != Phase.RETURNING && phase != Phase.STARTING)) return false
        phase = Phase.FULLSCREEN
        return true
    }

    @Synchronized fun reset() { phase = Phase.FULLSCREEN }
}
