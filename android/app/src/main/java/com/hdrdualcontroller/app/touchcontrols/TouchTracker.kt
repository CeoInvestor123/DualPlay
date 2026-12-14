// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.touchcontrols

import android.view.MotionEvent

/**
 * MotionEvent adapter over [PointerTracker]. NIXANI v26: handles ACTION_CANCEL and a tracked finger that disappears from a
 * MOVE event; before, both left the control pressed ("held right") until the next tap, and a new ACTION_DOWN was ignored while
 * the stale finger was remembered.
 */
class TouchTracker
{
	private val tracker = PointerTracker()

	val currentPosition: Vector? get() = tracker.position

	var positionChangedCallback: ((Vector?) -> Unit)?
		get() = tracker.positionChangedCallback
		set(value) { tracker.positionChangedCallback = value }

	/** Forget the finger and report "released"; used on detach, pause and focus loss. */
	fun cancel() = tracker.cancel()

	fun touchEvent(event: MotionEvent)
	{
		when(event.actionMasked)
		{
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
				tracker.down(event.getPointerId(event.actionIndex), event.getX(event.actionIndex), event.getY(event.actionIndex),
					event.actionMasked == MotionEvent.ACTION_DOWN)

			MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP ->
				tracker.up(event.getPointerId(event.actionIndex), event.actionMasked == MotionEvent.ACTION_UP)

			MotionEvent.ACTION_CANCEL -> tracker.cancel()

			MotionEvent.ACTION_MOVE ->
			{
				val id = tracker.pointerId
				if(id != null)
				{
					val index = event.findPointerIndex(id)
					if(index >= 0)
						tracker.move(id, event.getX(index), event.getY(index))
					else
						tracker.cancel()
				}
			}
		}
	}
}
