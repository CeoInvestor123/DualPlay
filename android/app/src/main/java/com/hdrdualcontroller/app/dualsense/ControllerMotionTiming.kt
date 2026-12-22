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
			window.record(event.getHistoricalEventTime(i) * 1_000_000L)
		window.record(event.eventTime * 1_000_000L)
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
