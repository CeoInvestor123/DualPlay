// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.view.Display

/**
 * NIXANI v37: keep-awake helper for the stream on an external monitor (Samsung DeX). There is no separate activity any more (v34 showed a
 * black, non-focusable activity on the built-in display; the system could make that display the focused one and the app then had no focused
 * window: "Input dispatching timed out"). Only a SCREEN_DIM wake lock is used, so no window exists on the built-in display.
 * Android stops delivering controller input when the device is not interactive, hence the lock.
 */
object StreamDim
{
	const val DIM_BRIGHTNESS = 0.01f
	const val RESTORE_MS = 10_000L

	private var wakeLock: PowerManager.WakeLock? = null

	/**
	 * Fallback when the black screen on the built-in display cannot be shown: a SCREEN_DIM wake lock (deprecated but it works) keeps the
	 * built-in display on, dimmed. No ON_AFTER_RELEASE, so the screen is not forced on afterwards. Held only while a session runs.
	 */
	@Suppress("DEPRECATION")
	fun acquireWakeLock(context: Context): Boolean
	{
		if(wakeLock?.isHeld == true)
			return true
		return try
		{
			val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
			wakeLock = pm.newWakeLock(PowerManager.SCREEN_DIM_WAKE_LOCK, "nixani:stream-dim").also { it.setReferenceCounted(false); it.acquire(SAFETY_TIMEOUT_MS) }
			true
		}
		catch(e: Throwable)
		{
			StreamBackground.log("keep-awake: screen-dim wake lock failed: " + e.javaClass.simpleName + ": " + e.message)
			false
		}
	}

	fun hasWakeLock(): Boolean = wakeLock?.isHeld == true

	fun releaseWakeLock(): Boolean
	{
		val held = wakeLock?.isHeld == true
		runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
		wakeLock = null
		return held
	}

	/** "default display ON (interactive)" etc., for the log. */
	fun defaultDisplayState(context: Context): String
	{
		val state = runCatching {
			val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
			when(dm.getDisplay(Display.DEFAULT_DISPLAY)?.state)
			{
				Display.STATE_ON -> "ON"
				Display.STATE_OFF -> "OFF"
				Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND -> "DOZE"
				Display.STATE_ON_SUSPEND -> "ON_SUSPEND"
				Display.STATE_VR -> "VR"
				else -> "unknown"
			}
		}.getOrDefault("unknown")
		val interactive = runCatching { (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive }.getOrDefault(false)
		return "default display " + state + ", device " + (if(interactive) "interactive" else "NOT interactive")
	}

	/** Returns true if the wake lock was held. */
	fun close(): Boolean = releaseWakeLock()

	private const val SAFETY_TIMEOUT_MS = 6L * 60 * 60 * 1000
}
