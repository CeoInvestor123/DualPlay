// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.touchcontrols

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.core.view.children
import com.hdrdualcontroller.app.R

class ButtonView @JvmOverloads constructor(
	context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr)
{
	private val haptics = ButtonHaptics(context)

	var buttonPressed = false
		private set(value)
		{
			val diff = field != value
			field = value
			if(diff)
			{
				if(value)
					haptics.trigger()
				invalidate()
				buttonPressedCallback?.let { it(field) }
			}
		}

	var buttonPressedCallback: ((Boolean) -> Unit)? = null

	private val drawableIdle: Drawable?
	private val drawablePressed: Drawable?

	init
	{
		context.theme.obtainStyledAttributes(attrs, R.styleable.ButtonView, 0, 0).apply {
			drawableIdle = getDrawable(R.styleable.ButtonView_drawableIdle)
			drawablePressed = getDrawable(R.styleable.ButtonView_drawablePressed)
			recycle()
		}

		isClickable = true
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)
		val drawable = if(buttonPressed) drawablePressed else drawableIdle
		drawable?.setBounds(paddingLeft, paddingTop, width - paddingRight, height - paddingBottom)
		drawable?.draw(canvas)
	}

	/**
	 * If this button overlaps with others in the same layout,
	 * let the one whose center is closest to the touch handle it.
	 */
	private fun bestFittingTouchView(x: Float, y: Float): View
	{
		val loc = locationOnScreen + Vector(x, y)
		return (parent as? ViewGroup)?.children?.filter {
			it is ButtonView
		}?.filter {
			val pos = it.locationOnScreen
			loc.x >= pos.x && loc.x < pos.x + it.width && loc.y >= pos.y && loc.y < pos.y + it.height
		}?.sortedBy {
			(loc - (it.locationOnScreen + Vector(it.width.toFloat(), it.height.toFloat()) * 0.5f)).lengthSq
		}?.firstOrNull() ?: this
	}

	/** The finger that pressed this button; only its UP releases it (a second finger lifting must not). */
	private var pressPointerId = -1

	override fun onTouchEvent(event: MotionEvent): Boolean
	{
		when(event.actionMasked)
		{
			MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
				if(bestFittingTouchView(event.getX(event.actionIndex), event.getY(event.actionIndex)) != this)
					return false
				if(event.actionMasked == MotionEvent.ACTION_DOWN)
					releaseTouch() // a stale press that never saw its UP/CANCEL ends before this new one starts
				if(!buttonPressed)
				{
					pressPointerId = event.getPointerId(event.actionIndex)
					buttonPressed = true
				}
			}
			MotionEvent.ACTION_UP -> releaseTouch()
			MotionEvent.ACTION_POINTER_UP -> {
				if(event.getPointerId(event.actionIndex) == pressPointerId)
					releaseTouch()
			}
			// NIXANI v26: a cancelled gesture (system gesture, window focus loss, parent took over) used to leave the button pressed.
			MotionEvent.ACTION_CANCEL -> releaseTouch()
			MotionEvent.ACTION_MOVE -> {
				// the pressing finger is no longer part of the gesture: release instead of holding forever
				if(buttonPressed && event.findPointerIndex(pressPointerId) < 0)
					releaseTouch()
			}
		}
		return true
	}

	/** NIXANI v26: release the button (detach, pause, focus loss, hidden, cancelled touch). */
	fun releaseTouch()
	{
		pressPointerId = -1
		buttonPressed = false
	}

	override fun onDetachedFromWindow()
	{
		releaseTouch()
		super.onDetachedFromWindow()
	}

	override fun onWindowFocusChanged(hasWindowFocus: Boolean)
	{
		super.onWindowFocusChanged(hasWindowFocus)
		if(!hasWindowFocus)
			releaseTouch()
	}
}