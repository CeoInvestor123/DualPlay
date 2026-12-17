// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

/** The HID bridge stays active between PiP exit and the first usable Android controller event. */
internal class PipInputRouting {
    private enum class Phase { FULLSCREEN, STARTING, PIP, RETURNING }
    @Volatile private var phase = Phase.FULLSCREEN

    val inPip: Boolean get() = phase == Phase.PIP
    val feedHid: Boolean get() = phase != Phase.FULLSCREEN
    val returning: Boolean get() = phase == Phase.RETURNING

    /** A fresh connected session or reattached pad may need HID before Android sends its first event. */
    @Synchronized fun beginStartup(): Boolean {
        if (phase != Phase.FULLSCREEN) return false
        phase = Phase.STARTING
        return true
    }

    @Synchronized fun enterPip() { phase = Phase.PIP }
    @Synchronized fun beginReturn(): Boolean {
        if (phase != Phase.PIP) return false
        phase = Phase.RETURNING
        return true
    }

    @Synchronized fun confirmAndroidEvent(): Boolean {
        if (phase != Phase.RETURNING && phase != Phase.STARTING) return false
        phase = Phase.FULLSCREEN
        return true
    }

    @Synchronized fun reset() { phase = Phase.FULLSCREEN }
}
