// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.touchcontrols

/**
 * NIXANI: the pure part of [TouchTracker] (no MotionEvent), so the press/release rules can be unit tested.
 *
 * It follows one finger. Whatever way the touch ends (up, pointer up, cancel, the finger missing from a move event, a new
 * first-finger DOWN while an old one is still remembered, or an explicit [cancel] from detach/pause/focus loss) the position
 * goes back to null exactly once, which is what releases the control.
 */
class PointerTracker
{
	var position: Vector? = null
		private set(value)
		{
			field = value
			positionChangedCallback?.let { it(value) }
		}

	var positionChangedCallback: ((Vector?) -> Unit)? = null

	var pointerId: Int? = null
		private set

	val isTracking get() = pointerId != null

	/** [first] is true for ACTION_DOWN (no other finger is down any more), false for ACTION_POINTER_DOWN. */
	fun down(id: Int, x: Float, y: Float, first: Boolean)
	{
		if(first)
			cancel() // anything still remembered here lost its UP/CANCEL: release it before starting again
		else if(pointerId != null)
			return // a second finger on the same control is ignored
		pointerId = id
		position = Vector(x, y)
	}

	fun move(id: Int, x: Float, y: Float)
	{
		if(pointerId == id)
			position = Vector(x, y)
	}

	/** [last] is true for ACTION_UP: no finger is down any more, so whatever is tracked ends, whatever its id. */
	fun up(id: Int, last: Boolean)
	{
		if(last || id == pointerId)
			cancel()
	}

	fun cancel()
	{
		if(pointerId == null && position == null)
			return
		pointerId = null
		position = null
	}
}
