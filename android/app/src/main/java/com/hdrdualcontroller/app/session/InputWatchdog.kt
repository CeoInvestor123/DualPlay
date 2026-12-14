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

	enum class Change { NONE, STARTED, STOPPED }

	/** A new session or window: the clock for "no events" starts now. */
	fun reset(now: Long)
	{
		feeding = false
		lastReal = now
		firstChange = 0L
		changes = 0
	}

	/** Milliseconds since the last joystick or key event ([now] - last). */
	fun quietFor(now: Long): Long = now - lastReal

	/** A joystick or key event arrived. Returns STOPPED when that ends the HID feeding. */
	fun onRealEvent(now: Long): Change
	{
		lastReal = now
		firstChange = 0L
		changes = 0
		if(feeding)
		{
			feeding = false
			return Change.STOPPED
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
	}

	/** Called every few hundred ms. Returns STARTED once when the events are judged lost. */
	fun tick(now: Long): Change
	{
		if(feeding || changes < minChanges || now - lastReal <= staleMs || now - firstChange < confirmMs)
			return Change.NONE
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
