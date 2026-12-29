// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import kotlin.math.roundToInt
import kotlin.math.abs
import java.util.Locale

/**
 * Pure XR Glasses Mode math: optical safe-area, stream scale, Pocket Screen Blackout
 * availability, native 16:9 letterboxing, and 60/120 Hz refresh lock.
 */
internal object XrGlassesPolicy {
	const val SCALE_MIN = 90
	const val SCALE_MAX = 100
	const val SCALE_DEFAULT_ON = 96
	const val SCALE_OFF = 100
	const val INSET_HORIZONTAL_DP = 36
	const val INSET_VERTICAL_DP = 24
	const val TRUE_BLACK = 0xFF000000.toInt()
	const val POCKET_BLACKOUT_BRIGHTNESS = 0.01f

	data class Insets(val horizontalDp: Int, val verticalDp: Int)

	fun clampScalePercent(percent: Int): Int = percent.coerceIn(SCALE_MIN, SCALE_MAX)

	fun defaultScalePercent(xrEnabled: Boolean): Int =
		if(xrEnabled) SCALE_DEFAULT_ON else SCALE_OFF

	/** XR off always renders at 100%. XR on uses the stored 90–100% value. */
	fun effectiveScalePercent(xrEnabled: Boolean, storedPercent: Int): Int =
		if(!xrEnabled) SCALE_OFF else clampScalePercent(storedPercent)

	fun scaleFraction(xrEnabled: Boolean, storedPercent: Int): Float =
		effectiveScalePercent(xrEnabled, storedPercent) / 100f

	fun hudInsetsDp(
		xrEnabled: Boolean,
		horizontalDp: Int = INSET_HORIZONTAL_DP,
		verticalDp: Int = INSET_VERTICAL_DP
	): Insets = if(!xrEnabled) Insets(0, 0)
		else Insets(horizontalDp.coerceAtLeast(0), verticalDp.coerceAtLeast(0))

	fun pocketBlackoutAvailable(isTv: Boolean): Boolean = !isTv

	fun pocketBlackoutActive(
		optionOn: Boolean,
		isTv: Boolean,
		xrEnabled: Boolean,
		externalDisplay: Boolean
	): Boolean = optionOn && pocketBlackoutAvailable(isTv) && (xrEnabled || externalDisplay)

	/** Dim only the handheld panel. Never dim glasses or another external display. */
	fun dimHandheldWindow(pocketBlackoutActive: Boolean, streamOnExternalDisplay: Boolean): Boolean =
		pocketBlackoutActive && !streamOnExternalDisplay

	fun preferNative16x9(isTv: Boolean, xrEnabled: Boolean, externalDisplay: Boolean): Boolean =
		xrEnabled || (!isTv && externalDisplay)

	fun useTrueBlackBackground(xrEnabled: Boolean): Boolean = xrEnabled

	fun lowGlareOverlay(xrEnabled: Boolean): Boolean = xrEnabled

	fun restorePocketBlackout(exiting: Boolean, pausing: Boolean, doubleTap: Boolean): Boolean =
		exiting || pausing || doubleTap

    /** Only a positive display-name identification is automatic; generic TV/USB-C displays
     * require the manual XR toggle so a normal television never changes presentation. */
    fun namedXrDisplay(name: String?): Boolean {
        val normalized = name.orEmpty().lowercase(Locale.ROOT)
        if(normalized.contains("pocket tv")) return false
        return listOf("viture", "rayneo", "xreal", "rokid", "nreal").any { normalized.contains(it) }
    }

    fun enabled(manual: Boolean, auto: Boolean, currentName: String?, isTv: Boolean, connectedNames: List<String>,
        autoExternal: Boolean = false, externalDisplay: Boolean = false): Boolean =
        manual || (auto && (namedXrDisplay(currentName) || (isTv && connectedNames.any(::namedXrDisplay)))) ||
            (autoExternal && externalDisplay && !isTv)

    /** Safe output preference; never invent a mode that Android did not report. */
    fun normalizeRefreshPreference(hz: Int): Int = if(hz == 60 || hz == 120) hz else 0

    // An already compatible TV output needs no mode switch request in Auto.
    fun retainTvMode(isTv: Boolean, requestedHz: Int, currentModeId: Int?, selectedModeId: Int?): Boolean =
        isTv && normalizeRefreshPreference(requestedHz) == 0 && currentModeId != null && currentModeId == selectedModeId

	/**
	 * Prefer an exact 60 Hz or 120 Hz mode so a 60 fps stream lands on a matching cadence.
	 * 120 Hz wins when both exist. Other rates (90, 144, …) are ignored.
	 */
    fun chooseRefreshHz(availableHz: List<Float>, streamFps: Int, preferStable: Boolean = false,
        currentHz: Float? = null, requestedHz: Int = 0): Float? {
        if(streamFps <= 0) return null
        val candidates = availableHz.filter { it.isFinite() && it > 0f }
            .map { it.roundToInt() }.filter { it == 60 || it == 120 }.distinct().filter {
                val ratio = it.toFloat() / streamFps
                ratio >= 0.97f && abs(ratio - ratio.roundToInt()) < 0.03f
            }
        if(candidates.isEmpty()) return null
        val requested = normalizeRefreshPreference(requestedHz)
        if(requested in candidates) return requested.toFloat()
        val current = currentHz?.takeIf { it.isFinite() }?.roundToInt()
        if(preferStable && current != null && current in candidates) return current.toFloat()
        return (if(preferStable || streamFps <= 30) candidates.minOrNull() else candidates.maxOrNull())?.toFloat()
    }
}
