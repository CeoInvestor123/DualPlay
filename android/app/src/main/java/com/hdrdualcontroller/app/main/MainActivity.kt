// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.main

import android.os.Bundle
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import com.hdrdualcontroller.app.input.SystemInput
import android.view.KeyEvent
import android.view.MotionEvent
import com.hdrdualcontroller.app.dualsense.ControllerMotionTiming
import com.hdrdualcontroller.app.dualsense.UnbufferedJoystickDispatch
import com.hdrdualcontroller.app.stream.LiveStream
import com.hdrdualcontroller.app.stream.StreamBackground
import com.hdrdualcontroller.app.input.LivePhysicalInput
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.hdrdualcontroller.app.ui.AppNavHost
import com.hdrdualcontroller.app.ui.theme.DualPlayTheme

class MainActivity: ComponentActivity()
{
	// NIXANI v29: while the Button mapping screen is visible it receives the controller's key and joystick events (live highlight).
	private val inputDeliveryPreferences by lazy { com.hdrdualcontroller.app.common.Preferences(this) }
    private val isTvDevice by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
		(resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION }

	private fun applyAutoRotation()
	{
		if(isTvDevice) return
		requestedOrientation = if(com.hdrdualcontroller.app.common.Preferences(this).autoScreenRotation)
			android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
		else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LOCKED
	}

	private inline fun dispatchComposeKeySafely(block: () -> Boolean): Boolean =
        try { block() } catch (e: IllegalStateException) {
            if (!isDetachedFocusRequester(e)) throw e
            android.util.Log.w("FirstSin", "Ignored key routed to a detached Compose focus node")
            true
        }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
		if(SystemInput.isVolumeKey(event.keyCode) ||
			(isTvDevice && SystemInput.isTvRemoteNavigation(event.keyCode, event.source, event.device?.sources ?: 0)))
			return dispatchComposeKeySafely { super.dispatchKeyEvent(event) }
		// PiP has neutral gameplay input. Do not let the gamepad also activate console cards.
		if(StreamBackground.pipHomeInput.active && (SystemInput.gameController(event.source) ||
			SystemInput.gameController(event.device?.sources ?: 0) || KeyEvent.isGamepadButton(event.keyCode))) return true
		return LivePhysicalInput.onKey(event) || dispatchComposeKeySafely { super.dispatchKeyEvent(event) }
	}

	override fun onNewIntent(intent: android.content.Intent) {
		super.onNewIntent(intent)
		setIntent(intent)
		if(LiveStream.shouldReturnToStream()) LiveStream.bringToFront(this)
	}

	override fun onResume() {
		super.onResume()
        window.decorView.post { Thread({ com.hdrdualcontroller.app.common.CrashLogger.guardBackground("SyncStartup", { task, error -> com.hdrdualcontroller.app.common.CrashLogger.backgroundFailure(applicationContext, task, error) }) { com.hdrdualcontroller.app.sync.SyncReceiveService.startIfEnabled(applicationContext) } }, "SyncStartup").start() }
		volumeControlStream = AudioManager.STREAM_MUSIC
		applyAutoRotation()
		if(inputDeliveryPreferences.controllerUnbufferedDispatch) UnbufferedJoystickDispatch.request(window.decorView) else UnbufferedJoystickDispatch.clear(window.decorView)
		// The TV launcher brings this root activity forward. A stream that survived Home
		// lives in StreamActivity and has to be moved back on top.
		if(LiveStream.shouldReturnToStream()) LiveStream.bringToFront(this)
	}

	override fun onWindowFocusChanged(hasFocus: Boolean) {
		super.onWindowFocusChanged(hasFocus)
		if(hasFocus && inputDeliveryPreferences.controllerUnbufferedDispatch) UnbufferedJoystickDispatch.request(window.decorView) else UnbufferedJoystickDispatch.clear(window.decorView)
	}

	private var timingDeviceId: Int? = null
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val device = event.device
        if(StreamBackground.pipHomeInput.active && (SystemInput.gameController(event.source) ||
            SystemInput.gameController(device?.sources ?: 0))) return true
        if(ControllerMotionTiming.isDualSenseMotion(event) && device != null) {
            val timing = com.hdrdualcontroller.app.dualsense.liveControllerTiming
            if(timingDeviceId != device.id) {
                timing.reset()
                timingDeviceId = device.id
            }
            ControllerMotionTiming.record(timing, event)
        }
        return LivePhysicalInput.onMotion(event) || super.dispatchGenericMotionEvent(event)
    }

	override fun onCreate(savedInstanceState: Bundle?)
	{
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
        applyAutoRotation()
		if(LiveStream.shouldReturnToStream()) LiveStream.bringToFront(this)
		setContent {
			DualPlayTheme {
				val background = MaterialTheme.colorScheme.background
				androidx.compose.runtime.SideEffect {
					window.decorView.setBackgroundColor(android.graphics.Color.argb(
						(background.alpha * 255).toInt(), (background.red * 255).toInt(),
						(background.green * 255).toInt(), (background.blue * 255).toInt()))
				}
				// Surface fija el color de texto y el fondo para todas las pantallas (también la guía de primer arranque).
				Surface(Modifier.fillMaxSize(), color = background) {
					AppNavHost()
				}
			}
		}
	}
}


internal fun isDetachedFocusRequester(error: IllegalStateException): Boolean =
    error.message?.contains("FocusRequester is not initialized", ignoreCase = true) == true
