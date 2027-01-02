// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.view.InputDevice
import android.view.MotionEvent
import android.view.View

/** Records genuine Android joystick timestamps, including batched historical samples. */
internal object ControllerMotionTiming
{
	fun record(window: ControllerTimingWindow, event: MotionEvent)
	{
		for(i in 0 until event.historySize)
            window.record(if(android.os.Build.VERSION.SDK_INT >= 34) event.getHistoricalEventTimeNanos(i) else event.getHistoricalEventTime(i) * 1_000_000L)
        window.record(if(android.os.Build.VERSION.SDK_INT >= 34) event.eventTimeNanos else event.eventTime * 1_000_000L)
		ControllerStickMotion.note(event)
	}

	fun isDualSenseMotion(event: MotionEvent): Boolean
	{
		val device = event.device ?: return false
		return device.vendorId == 0x054c &&
			(device.productId == 0x0ce6 || device.productId == 0x0df2) &&
			event.isFromSource(InputDevice.SOURCE_JOYSTICK) &&
			event.actionMasked == MotionEvent.ACTION_MOVE
	}
}

/** Stick or trigger movement used to decide whether a sample-rate grade is meaningful. Idle reports are not graded. */
internal object ControllerStickMotion
{
	@Volatile private var lastActiveMs = 0L

	fun note(event: MotionEvent)
	{
		val left = kotlin.math.hypot(event.getAxisValue(MotionEvent.AXIS_X).toDouble(), event.getAxisValue(MotionEvent.AXIS_Y).toDouble())
		val right = kotlin.math.hypot(event.getAxisValue(MotionEvent.AXIS_Z).toDouble(), event.getAxisValue(MotionEvent.AXIS_RZ).toDouble())
		val trigger = maxOf(event.getAxisValue(MotionEvent.AXIS_LTRIGGER), event.getAxisValue(MotionEvent.AXIS_RTRIGGER),
			event.getAxisValue(MotionEvent.AXIS_BRAKE), event.getAxisValue(MotionEvent.AXIS_GAS))
		if(left > 0.18 || right > 0.18 || trigger > 0.12)
			lastActiveMs = android.os.SystemClock.uptimeMillis()
	}

	fun activeRecently(nowMs: Long = android.os.SystemClock.uptimeMillis(), windowMs: Long = 1500L) =
		lastActiveMs > 0L && nowMs - lastActiveMs <= windowMs

	fun reset() { lastActiveMs = 0L }
}

/** Ask Android not to batch joystick/gamepad events to the display frame. Not a hardware poll rate. */
internal object UnbufferedJoystickDispatch
{
	fun request(view: View?)
	{
		if(view == null || !view.isAttachedToWindow) return
		view.requestUnbufferedDispatch(InputDevice.SOURCE_JOYSTICK or InputDevice.SOURCE_GAMEPAD)
	}

	fun clear(view: View?)
	{
		if(view == null || !view.isAttachedToWindow) return
		view.requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_NONE)
	}
}
