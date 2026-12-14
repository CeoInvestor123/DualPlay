// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.dualsense

import android.content.Context
import android.os.CombinedVibration
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.InputDevice

/**
 * NIXANI: rumble fallback when output reports can't reach the DualSense. Prefers the controller's own motors through
 * InputDevice.getVibratorManager() (Android 12+, hid-playstation force feedback, works over Bluetooth and USB);
 * otherwise the phone's vibrator, only if the user keeps "Rumble" (phone vibration) on.
 */
class ControllerVibrator private constructor(
    val description: String,
    private val manager: VibratorManager?,
    private val phone: Vibrator?
)
{
    private var lastAmplitude = 0
    private var lastStartMs = 0L

    /** amplitude 0..255; 0 stops. Rate-limited: a running one-shot is only renewed when it changes or is about to end. */
    fun set(amplitude: Int)
    {
        val amp = amplitude.coerceIn(0, 255)
        val now = System.currentTimeMillis()
        try
        {
            if (amp == 0)
            {
                if (lastAmplitude != 0) { manager?.cancel(); phone?.cancel() }
                lastAmplitude = 0
                return
            }
            if (amp == lastAmplitude && now - lastStartMs < RENEW_MS)
                return
            val effect = VibrationEffect.createOneShot(PULSE_MS, amp)
            if (manager != null) manager.vibrate(CombinedVibration.createParallel(effect)) else phone?.vibrate(effect)
            lastAmplitude = amp
            lastStartMs = now
        }
        catch (_: Exception) {}
    }

    fun stop() = set(0)

    companion object
    {
        private const val PULSE_MS = 150L
        private const val RENEW_MS = 100L

        /** Controller motors if a gamepad exposes vibrators (Sony first), else the phone if allowed, else null. */
        fun find(context: Context, allowPhone: Boolean): ControllerVibrator?
        {
            val pads = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
                .filter { (it.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD || (it.sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK }
            val withMotors = pads.filter { d -> try { d.vibratorManager.vibratorIds.isNotEmpty() } catch (_: Exception) { false } }
            val pad = withMotors.firstOrNull { it.vendorId == DualSenseUsbOutput.VENDOR_SONY } ?: withMotors.firstOrNull()
            if (pad != null)
            {
                val vm = pad.vibratorManager
                val amp = vm.vibratorIds.all { vm.getVibrator(it).hasAmplitudeControl() }
                return ControllerVibrator("controller '" + pad.name + "' (vendor 0x" + Integer.toHexString(pad.vendorId) + ", " + vm.vibratorIds.size + " motors, amplitude control=" + amp + ")", vm, null)
            }
            if (allowPhone)
            {
                val v = context.getSystemService(VibratorManager::class.java)?.defaultVibrator
                if (v != null && v.hasVibrator())
                    return ControllerVibrator("phone vibrator (no controller motors found; gamepads seen: " + pads.size + ")", null, v)
            }
            return null
        }
    }
}
