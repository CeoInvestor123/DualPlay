// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Persistent in-stream Quick Settings gear placement, clamped to the safe screen edges. */
internal object GearButtonPosition
{
	const val TOP_LEFT = 0
	const val TOP_RIGHT = 1
	const val BOTTOM_LEFT = 2
	const val BOTTOM_RIGHT = 3
	const val PREFS = "streamTools"
	const val KEY_CORNER = "gear_corner"
	const val KEY_X = "gear_x"
	const val KEY_Y = "gear_y"

	data class Point(val x: Float, val y: Float)
	data class Saved(val corner: Int, val x: Float, val y: Float)

	fun clamp(x: Float, y: Float, width: Float, height: Float, button: Float, insetLeft: Float, insetTop: Float, insetRight: Float, insetBottom: Float): Point
	{
		val minX = insetLeft
		val minY = insetTop
		val maxX = (width - insetRight - button).coerceAtLeast(minX)
		val maxY = (height - insetBottom - button).coerceAtLeast(minY)
		return Point(x.coerceIn(minX, maxX), y.coerceIn(minY, maxY))
	}

	fun cornerPoint(corner: Int, width: Float, height: Float, button: Float, insetLeft: Float, insetTop: Float, insetRight: Float, insetBottom: Float): Point
	{
		val left = insetLeft
		val top = insetTop
		val right = (width - insetRight - button).coerceAtLeast(left)
		val bottom = (height - insetBottom - button).coerceAtLeast(top)
		return when(corner.coerceIn(0, 3))
		{
			TOP_RIGHT -> Point(right, top)
			BOTTOM_LEFT -> Point(left, bottom)
			BOTTOM_RIGHT -> Point(right, bottom)
			else -> Point(left, top)
		}
	}

	fun snapCorner(x: Float, y: Float, width: Float, height: Float): Int
	{
		val right = x > width / 2f
		val bottom = y > height / 2f
		return when
		{
			!right && !bottom -> TOP_LEFT
			right && !bottom -> TOP_RIGHT
			!right && bottom -> BOTTOM_LEFT
			else -> BOTTOM_RIGHT
		}
	}

	fun label(corner: Int) = when(corner.coerceIn(0, 3))
	{
		TOP_RIGHT -> "Top-Right"
		BOTTOM_LEFT -> "Bottom-Left"
		BOTTOM_RIGHT -> "Bottom-Right"
		else -> "Top-Left"
	}

	fun reset(): Saved = Saved(TOP_LEFT, Float.NaN, Float.NaN)

	fun resolve(saved: Saved, width: Float, height: Float, button: Float, insetLeft: Float, insetTop: Float, insetRight: Float, insetBottom: Float): Point
	{
		if(saved.x.isNaN() || saved.y.isNaN())
			return cornerPoint(saved.corner, width, height, button, insetLeft, insetTop, insetRight, insetBottom)
		return clamp(saved.x, saved.y, width, height, button, insetLeft, insetTop, insetRight, insetBottom)
	}
}
