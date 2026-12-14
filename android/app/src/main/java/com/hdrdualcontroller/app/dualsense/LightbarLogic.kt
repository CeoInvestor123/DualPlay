package com.hdrdualcontroller.app.dualsense

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * NIXANI: DualSense lightbar colour, pure logic (unit tested): which colour is shown and written, and the hue/brightness sliders.
 * Colours are 0xRRGGBB.
 */
object LightbarLogic
{
	/** The DualSense lights its lightbar blue when nothing else has set it. */
	const val DEFAULT_COLOR = 0x0000FF

	/** Eight presets offered in the in-stream lightbar sheet. */
	val PRESETS = listOf(0xFF0000, 0xFF7A00, 0xFFE000, 0x00C000, 0x00D8D8, 0x0040FF, 0x9000FF, 0xFF40A0, 0xFFFFFF)

	/** The colour the controller should show: the override while it is on, else the game's colour, else the default. */
	fun effective(override: Int?, game: Int?): Int = override ?: game ?: DEFAULT_COLOR

	fun hex(rgb: Int): String = "#%06X".format(rgb and 0xFFFFFF)

	/** hue 0..360, saturation and value 0..1 -> 0xRRGGBB */
	fun hsvToRgb(hue: Float, saturation: Float, value: Float): Int
	{
		val h = ((hue % 360f) + 360f) % 360f
		val c = value.coerceIn(0f, 1f) * saturation.coerceIn(0f, 1f)
		val x = c * (1f - abs((h / 60f) % 2f - 1f))
		val m = value.coerceIn(0f, 1f) - c
		val (r, g, b) = when
		{
			h < 60f -> Triple(c, x, 0f)
			h < 120f -> Triple(x, c, 0f)
			h < 180f -> Triple(0f, c, x)
			h < 240f -> Triple(0f, x, c)
			h < 300f -> Triple(x, 0f, c)
			else -> Triple(c, 0f, x)
		}
		return (((r + m) * 255f).roundToInt() shl 16) or (((g + m) * 255f).roundToInt() shl 8) or ((b + m) * 255f).roundToInt()
	}

	/** 0xRRGGBB -> (hue 0..360, saturation 0..1, value 0..1) */
	fun rgbToHsv(rgb: Int): Triple<Float, Float, Float>
	{
		val r = ((rgb shr 16) and 0xff) / 255f
		val g = ((rgb shr 8) and 0xff) / 255f
		val b = (rgb and 0xff) / 255f
		val max = maxOf(r, g, b)
		val min = minOf(r, g, b)
		val d = max - min
		var h = when
		{
			d == 0f -> 0f
			max == r -> 60f * (((g - b) / d) % 6f)
			max == g -> 60f * ((b - r) / d + 2f)
			else -> 60f * ((r - g) / d + 4f)
		}
		if(h < 0f) h += 360f
		return Triple(h, if(max == 0f) 0f else d / max, max)
	}
}
