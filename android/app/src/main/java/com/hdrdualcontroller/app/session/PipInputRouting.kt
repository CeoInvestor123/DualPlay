// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

/** Foreground ownership and Android input recovery are separate. A single
 * observed button must not end joystick recovery (or vice versa).
 */
internal class PipInputRouting {
    enum class Event { KEY, MOTION }
    private enum class Phase { FULLSCREEN, STARTING, PIP, WAITING_FOCUS, RETURNING }
    private data class State(
        val phase: Phase = Phase.FULLSCREEN,
        val foreground: Boolean = false,
        val keys: Boolean = false,
        val motion: Boolean = false
    ) {
        val allowsGameplay get() = foreground && phase != Phase.PIP && phase != Phase.WAITING_FOCUS
        val bridging get() = allowsGameplay && (phase == Phase.STARTING || phase == Phase.RETURNING)
    }
    // Publish phase and ownership together to HID/sensor threads.
    @Volatile private var state = State()
    val inPip get() = state.phase == Phase.PIP
    val windowActive get() = state.foreground
    val allowsGameplay get() = state.allowsGameplay
    val feedHid get() = state.bridging
    val needsHidKeys get() = state.let { it.bridging && !it.keys }
    val needsHidMotion get() = state.let { it.bridging && !it.motion }
    val returning get() = state.let { it.phase == Phase.WAITING_FOCUS || it.phase == Phase.RETURNING }

    @Synchronized fun setWindowActive(active: Boolean): Boolean {
        val previous = state
        val next = active && previous.phase != Phase.PIP
        if (previous.foreground == next) return false
        val phase = when {
            next && previous.phase == Phase.WAITING_FOCUS -> Phase.RETURNING
            next && previous.phase == Phase.FULLSCREEN -> Phase.STARTING
            else -> previous.phase
        }
        state = State(phase, next)
        return true
    }

    @Synchronized fun beginStartup(): Boolean {
        if (state.phase != Phase.FULLSCREEN) return false
        state = State(Phase.STARTING, state.foreground)
        return true
    }

    @Synchronized fun enterPip() { state = State(Phase.PIP) }

    @Synchronized fun beginReturn(): Boolean {
        if (state.phase != Phase.PIP) return false
        state = State(Phase.WAITING_FOCUS)
        return true
    }

    /** Non-HID gamepads need no two-channel proof; DualSense has a separate
     * HID bridge for keys and axes, and releases each only when usable.
     */
    @Synchronized fun confirmAndroidEvent(event: Event, requiresBoth: Boolean): Boolean {
        val before = state
        if (!before.bridging) return false
        val keys = before.keys || event == Event.KEY
        val motion = before.motion || event == Event.MOTION
        state = if (!requiresBoth || (keys && motion)) State(Phase.FULLSCREEN, true)
                else before.copy(keys = keys, motion = motion)
        return state != before
    }

    /** Recovery starts with the standard Android route, without changing window ownership. */
    @Synchronized fun preferAndroid() {
        if (state.allowsGameplay) state = State(Phase.FULLSCREEN, true)
    }

    @Synchronized fun reset() { state = State() }

    companion object {
        /** On phones require top-resumed + actual focus; external displays
         * retain per-window ownership for DeX and Android TV compatibility. */
        fun ownsForeground(resumed: Boolean, focused: Boolean, pip: Boolean,
                           finishing: Boolean, topResumed: Boolean, externalDisplay: Boolean): Boolean =
            resumed && focused && !pip && !finishing && (topResumed || externalDisplay)
    }
}

/** Blocks only First Sin's underlying home UI while a live stream is in PiP.
 * Android's launcher and other apps retain their normal focus and input. */
internal class PipHomeInputGate {
    @Volatile private var owner: Any? = null
    val active: Boolean get() = owner != null

    @Synchronized fun update(token: Any, inPip: Boolean) {
        if (inPip) owner = token
        else if (owner === token) owner = null
    }
}
