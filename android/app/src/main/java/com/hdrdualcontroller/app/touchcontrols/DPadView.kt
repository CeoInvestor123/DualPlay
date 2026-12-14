// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.touchcontrols

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.vectordrawable.graphics.drawable.VectorDrawableCompat
import com.hdrdualcontroller.app.R
import kotlin.math.PI

class DPadView @JvmOverloads constructor(
	context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr)
{
	private val haptics = ButtonHaptics(context)

	var state: DPadDirection? = null
		private set

	var stateChangeCallback: ((DPadDirection?) -> Unit)? = null

	private val dpadIdleDrawable = VectorDrawableCompat.create(resources, R.drawable.control_dpad_idle, null)
	private val dpadLeftDrawable = VectorDrawableCompat.create(resources, R.drawable.control_dpad_left, null)
	private val dpadLeftUpDrawable = VectorDrawableCompat.create(resources, R.drawable.control_dpad_left_up, null)

	private val touchTracker = TouchTracker().also {
		it.positionChangedCallback = this::updateState
	}

	override fun onDraw(canvas: Canvas)
	{
		super.onDraw(canvas)

		val state = state
		val drawable: VectorDrawableCompat?
		if(state != null)
		{
			drawable = if(state.isDiagonal) dpadLeftUpDrawable else dpadLeftDrawable
			when(state)
			{
				DPadDirection.UP, DPadDirection.RIGHT_UP -> canvas.rotate(90f, width.toFloat() * 0.5f, height.toFloat() * 0.5f)
				DPadDirection.DOWN, DPadDirection.LEFT_DOWN -> canvas.rotate(90f*3f, width.toFloat() * 0.5f, height.toFloat() * 0.5f)
				DPadDirection.LEFT, DPadDirection.LEFT_UP -> {}
				DPadDirection.RIGHT, DPadDirection.RIGHT_DOWN -> canvas.rotate(90f*2f, width.toFloat() * 0.5f, height.toFloat() * 0.5f)
			}
		}
		else
			drawable = dpadIdleDrawable

		drawable?.setBounds(paddingLeft, paddingTop, width - paddingRight, height - paddingBottom)
		//drawable?.alpha = 127
		drawable?.draw(canvas)
	}

	private fun updateState(position: Vector?)
	{
		val newState = DPadMath.nextState(position, width.toFloat(), height.toFloat(), state)

		if(state != newState)
		{
			if(newState != null)
				haptics.trigger()
			state = newState
			invalidate()
			stateChangeCallback?.let { it(state) }
		}
	}

	override fun onTouchEvent(event: MotionEvent): Boolean
	{
		touchTracker.touchEvent(event)
		return true
	}

	/** NIXANI v26: let go of the finger (detach, pause, focus loss, hidden); releases the direction. */
	fun releaseTouch() = touchTracker.cancel()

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
