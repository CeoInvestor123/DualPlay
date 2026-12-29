// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/** Logs the main-thread stack if a posted ping is not answered within the stall window. */
object MainThreadWatchdog
{
	private const val STALL_MS = 2500L
	private val main = Handler(Looper.getMainLooper())
	@Volatile private var lastAck = 0L
	@Volatile private var running = false

	fun start()
	{
		if(running) return
		running = true
		lastAck = SystemClock.uptimeMillis()
		tick()
	}

	private fun tick()
	{
		if(!running) return
		val sent = SystemClock.uptimeMillis()
		main.post { lastAck = SystemClock.uptimeMillis() }
		main.postDelayed({
			val age = SystemClock.uptimeMillis() - lastAck
			if(age >= STALL_MS)
				Log.w("DualPlay", "Main thread stall ${age} ms\n" + Looper.getMainLooper().thread.stackTrace.joinToString("\n") { "  at $it" })
			tick()
		}, 1000L)
		if(sent == 0L) return
	}
}
