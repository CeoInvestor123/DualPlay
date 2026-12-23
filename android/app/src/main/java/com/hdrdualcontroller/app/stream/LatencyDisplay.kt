package com.hdrdualcontroller.app.stream

import android.app.Activity
import android.view.Display
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * NIXANI: Low latency mode, display part. A 60 fps stream shown on a 120 Hz panel (every frame for exactly two refreshes)
 * waits at most 8 ms for the next refresh instead of up to 16 ms, so the panel is kept at the highest refresh rate that is
 * an exact multiple of the stream frame rate (no judder). Only the refresh rate changes, never the resolution.
 */
object LatencyDisplay
{
	class Choice(val modeId: Int, val refresh: Float, val description: String)

	@Suppress("DEPRECATION")
	fun choose(activity: Activity, fps: Int): Choice?
	{
		if(fps <= 0)
			return null
		val display: Display = activity.display ?: return null
		val current = display.mode
		val sameSize = display.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
		val best = sameSize
			.filter {
				val ratio = it.refreshRate / fps
				ratio >= 0.97f && abs(ratio - ratio.roundToInt()) < 0.03f
			}
			.maxByOrNull { it.refreshRate } ?: return null
		val rates = sameSize.map { Math.round(it.refreshRate) }.distinct().sorted().joinToString("/")
		return Choice(best.modeId, best.refreshRate, "display modes " + rates + " Hz, stream " + fps + " fps, current " + Math.round(current.refreshRate) + " Hz, chose " + Math.round(best.refreshRate) + " Hz (mode " + best.modeId + ")")
	}

	/** XR Glasses Mode: lock to an exact 60 Hz or 120 Hz mode at the current size. */
	@Suppress("DEPRECATION")
	fun chooseXr(activity: Activity, fps: Int, preferStable: Boolean = false, requestedHz: Int = 0): Choice?
	{
		if(fps <= 0)
			return null
		val display: Display = activity.display ?: return null
		val current = display.mode
		val sameSize = display.supportedModes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
		val wanted = XrGlassesPolicy.chooseRefreshHz(sameSize.map { it.refreshRate }, fps, preferStable, current.refreshRate, requestedHz) ?: return null
		val eligible = sameSize.filter { abs(it.refreshRate - wanted) < 1f }
		val best = eligible.firstOrNull { it.modeId == current.modeId } ?: eligible.minByOrNull { abs(it.refreshRate - wanted) } ?: return null
		val rates = sameSize.map { Math.round(it.refreshRate) }.distinct().sorted().joinToString("/")
		return Choice(best.modeId, best.refreshRate, "XR refresh lock: display modes " + rates + " Hz, stream " + fps + " fps, current " + Math.round(current.refreshRate) + " Hz, chose " + Math.round(best.refreshRate) + " Hz (mode " + best.modeId + ")")
	}
}
