// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

/**
 * NIXANI v37: finds out that Android stopped delivering the controller to the stream window (joystick and key events go to the focused
 * window of the focused display; in Samsung DeX that can be another display, and the app then gets "no focused window" ANRs) while the
 * controller itself is still being used. The HID report poller keeps reading the pad, so a pad that changes while no joystick or key
 * event arrives for more than [staleMs] means the events are lost. Pure logic with an injected clock; no Android types.
 */
class InputWatchdog(private val staleMs: Long = STALE_MS, private val confirmMs: Long = CONFIRM_MS, private val minChanges: Int = MIN_CHANGES)
{
	/** True while the game is fed from the HID report because the events are lost. */
	var feeding = false
		private set
	private var lastReal = 0L
	private var firstChange = 0L
	private var changes = 0
	private var mismatchSince: Long? = null
	private var lastMismatch = 0L
	private var recoveryMatches = 0
	private var lastRecoveryMatch = 0L
	private var lastChange = 0L

	enum class Change { NONE, STARTED, STOPPED }

	/** A new session or window: the clock for "no events" starts now. */
	fun reset(now: Long)
	{
		feeding = false
		lastReal = now
		firstChange = 0L
		changes = 0
		mismatchSince = null
		lastMismatch = 0L
		recoveryMatches = 0
		lastRecoveryMatch = 0L
		lastChange = 0L
	}

	/** Milliseconds since the last joystick or key event ([now] - last). */
	fun quietFor(now: Long): Long = now - lastReal

	/** A joystick or key event arrived; only matching HID snapshots end fallback. */
	fun onRealEvent(now: Long): Change
	{
		lastReal = now
		// A sporadic event is not proof of recovery. Keep the fallback until
		// fresh matching HID snapshots confirm Android is following the pad.
		if(!feeding) {
			firstChange = 0L
			changes = 0
		}

		return Change.NONE
	}

	/** The polled HID report differs from the previous one. */
	/**
	 * The polled HID report differs from the previous one. [inUse] is true when the report shows the pad being used (a button, a trigger or a
	 * stick off centre); changes of an idle pad (noise, a resting value that differs from the event value) do not count.
	 */
	fun onHidChanged(now: Long, inUse: Boolean = true)
	{
		if(!inUse || now - lastReal <= staleMs)
			return
		if(changes == 0)
			firstChange = now
		changes++
		lastChange = now
	}

	/** Fresh snapshots can confirm a held control or missed release even when the
	 * HID values stop changing. Never infer a failure just from an idle pad. */
	fun onHidSnapshot(now: Long, mismatch: Boolean): Change {
		if(feeding) {
			if(mismatch || now - lastReal > 400L) {
				recoveryMatches = 0
				return Change.NONE
			}
			if(now - lastRecoveryMatch > 250L) recoveryMatches = 0
			lastRecoveryMatch = now
			if(++recoveryMatches >= 3) {
				feeding = false
				invalidateHid()
				return Change.STOPPED
			}
			return Change.NONE
		}
		if(!mismatch) {
			mismatchSince = null
			return Change.NONE
		}
		if(mismatchSince == null || now - lastMismatch > 300L) mismatchSince = now
		lastMismatch = now
		return Change.NONE
	}

	/** No fresh HID input: release fallback authority, not just its mismatch counters. */
	fun expireHid(): Boolean {
		val wasFeeding = feeding
		feeding = false
		invalidateHid()
		return wasFeeding
	}

	fun invalidateHid() {
		mismatchSince = null
		firstChange = 0
		changes = 0
		recoveryMatches = 0
		lastRecoveryMatch = 0L
	}

	/** Called every few hundred ms. Returns STARTED once when the events are judged lost. */
	fun tick(now: Long): Change
	{
		val confirmedMismatch = mismatchSince?.let { now - it >= 450L && now - lastMismatch <= 300L && now - lastReal >= 250L } == true
		val confirmedChanges = changes >= minChanges && now - lastReal > staleMs && now - firstChange >= confirmMs && now - lastChange <= 500L
		if(feeding || (!confirmedMismatch && !confirmedChanges)) return Change.NONE
		feeding = true
		return Change.STARTED
	}

	companion object
	{
		const val STALE_MS = 2000L
		const val CONFIRM_MS = 300L
		const val MIN_CHANGES = 3

		/** A stick axis inside this is taken as centred when comparing the HID report with the event state. */
		const val CENTRE = 2500

		fun centred(vararg axes: Int) = axes.all { kotlin.math.abs(it) < CENTRE }
	}
}
