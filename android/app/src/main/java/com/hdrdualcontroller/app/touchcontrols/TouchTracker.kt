// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.touchcontrols

import android.view.MotionEvent

class TouchTracker
{
	var currentPosition: Vector? = null
		private set(value)
		{
			field = value
			positionChangedCallback?.let { it(field) }
		}

	var positionChangedCallback: ((Vector?) -> Unit)? = null

	private var pointerId: Int? = null

	fun touchEvent(event: MotionEvent)
	{
		when(event.actionMasked)
		{
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
			{
				if(event.actionMasked == MotionEvent.ACTION_DOWN || pointerId == null)
				{
					if(pointerId != null) currentPosition = null
					pointerId = event.getPointerId(event.actionIndex)
					currentPosition = Vector(event.getX(event.actionIndex), event.getY(event.actionIndex))
				}
			}

			MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP ->
			{
				pointerId = null
				currentPosition = null
			}

			MotionEvent.ACTION_POINTER_UP ->
			{
				if(event.getPointerId(event.actionIndex) == pointerId)
				{
					pointerId = null
					currentPosition = null
				}
			}

			MotionEvent.ACTION_MOVE ->
			{
				val pointerId = pointerId
				if(pointerId != null)
				{
					val pointerIndex = event.findPointerIndex(pointerId)
					if(pointerIndex >= 0)
						currentPosition = Vector(event.getX(pointerIndex), event.getY(pointerIndex))
					else
					{
						this.pointerId = null
						currentPosition = null
					}
				}
			}
		}
	}
}