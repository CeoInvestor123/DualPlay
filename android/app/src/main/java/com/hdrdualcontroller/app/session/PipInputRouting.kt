// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

/** The HID bridge stays active between PiP exit and the first usable Android controller event. */
internal class PipInputRouting {
    private enum class Phase { FULLSCREEN, PIP, RETURNING }
    @Volatile private var phase = Phase.FULLSCREEN

    val inPip: Boolean get() = phase == Phase.PIP
    val feedHid: Boolean get() = phase != Phase.FULLSCREEN
    val returning: Boolean get() = phase == Phase.RETURNING

    @Synchronized fun enterPip() { phase = Phase.PIP }
    @Synchronized fun beginReturn(): Boolean {
        if (phase != Phase.PIP) return false
        phase = Phase.RETURNING
        return true
    }

    @Synchronized fun confirmAndroidEvent(): Boolean {
        if (phase != Phase.RETURNING) return false
        phase = Phase.FULLSCREEN
        return true
    }

    @Synchronized fun reset() { phase = Phase.FULLSCREEN }
}
