// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.input

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.view.InputDevice
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * NIXANI: "Test vibration". A short buzz on the left motor, then the right one, through Android's own vibrator service for the
 * controller (InputDevice.getVibratorManager, API 31), so it works without a stream.
 * v30: device enumeration and the vibrator calls run on a background executor (they are binder calls into the input/vibrator services and
 * were made from the click handler on the UI thread); [onResult] is called on the main thread with false if no controller can vibrate.
 * Which motor Android lists first is the platform's order for gamepads (left/strong first); not verifiable without a controller.
 */
object VibrationTest
{
	private val executor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { Thread(it, "VibrationTest").also { t -> t.isDaemon = true } }
	private val main = Handler(Looper.getMainLooper())

	/** Returns at once. */
	fun run(context: Context, onResult: (Boolean) -> Unit)
	{
		executor.execute {
			val ok = runBlocking()
			main.post { onResult(ok) }
		}
	}

	private fun runBlocking(): Boolean
	{
		if(Build.VERSION.SDK_INT < Build.VERSION_CODES.S)
			return false
		val manager = try
		{
			InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
				.filter { !it.isVirtual && it.sources and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD }
				.map { it.vibratorManager }.firstOrNull { it.vibratorIds.isNotEmpty() }
		}
		catch(_: Throwable) { null } ?: return false
		return try
		{
			val ids = manager.vibratorIds
			val effect = VibrationEffect.createOneShot(350, 255)
			val first = manager.getVibrator(ids[0])
			val second = manager.getVibrator(ids.getOrElse(1) { ids[0] })
			first.vibrate(effect)
			executor.schedule({ try { second.vibrate(effect) } catch(_: Throwable) {} }, 600, TimeUnit.MILLISECONDS)
			true
		}
		catch(_: Throwable) { false }
	}
}
