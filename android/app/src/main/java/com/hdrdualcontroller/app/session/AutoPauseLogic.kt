// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

/**
 * NIXANI v37: when the stream pauses by itself and when it may continue. Pure logic with an injected clock; no Android types.
 *
 * Causes: a phone call (ringing or active) and the active controller going away (debounced, so a Bluetooth blip does not pause).
 * Once paused the stream stays paused until every cause is gone AND the user presses a button ("waiting"). The overlay's Resume
 * button can force it; the cause that was forced is then ignored until it has cleared once.
 */
class AutoPauseLogic(private val debounceMs: Long = DEBOUNCE_MS)
{
	enum class Reason { CALL, CONTROLLER }
	enum class Event { NONE, PAUSED, REASON_CHANGED, CLEARED, RESUMED }

	var paused = false
		private set
	var reason: Reason? = null
		private set
	/** The cause is gone; the next button press resumes. */
	var waiting = false
		private set

	private var goneSince = -1L
	private var ignoredCall = false
	private var ignoredController = false
	private var lastCall = false
	private var lastController = false

	fun update(now: Long, callActive: Boolean, controllerPresent: Boolean, enabled: Boolean): Event
	{
		val controllerLost = if(!controllerPresent)
		{
			if(goneSince < 0L) goneSince = now
			now - goneSince >= debounceMs
		}
		else
		{
			goneSince = -1L
			false
		}
		lastCall = callActive
		lastController = controllerLost
		if(!callActive) ignoredCall = false
		if(!controllerLost) ignoredController = false
		if(!enabled)
		{
			if(paused)
			{
				clear()
				return Event.RESUMED
			}
			return Event.NONE
		}
		val cause = when
		{
			callActive && !ignoredCall -> Reason.CALL
			controllerLost && !ignoredController -> Reason.CONTROLLER
			else -> null
		}
		if(!paused)
		{
			if(cause == null)
				return Event.NONE
			paused = true
			reason = cause
			waiting = false
			return Event.PAUSED
		}
		if(cause == null)
		{
			if(!waiting)
			{
				waiting = true
				return Event.CLEARED
			}
			return Event.NONE
		}
		if(waiting || cause != reason)
		{
			waiting = false
			reason = cause
			return Event.REASON_CHANGED
		}
		return Event.NONE
	}

	/** A controller button was pressed. True when that resumes the stream. */
	fun onButton(): Boolean
	{
		if(!paused || !waiting)
			return false
		clear()
		return true
	}

	/** The Resume button on the overlay: resumes even while a cause is still present, which is then ignored until it has cleared. */
	fun forceResume(): Boolean
	{
		if(!paused)
			return false
		ignoredCall = lastCall
		ignoredController = lastController
		clear()
		return true
	}

	private fun clear()
	{
		paused = false
		reason = null
		waiting = false
	}

	companion object
	{
		const val DEBOUNCE_MS = 1000L
	}
}
