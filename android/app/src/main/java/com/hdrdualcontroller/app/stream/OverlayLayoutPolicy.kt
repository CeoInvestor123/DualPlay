// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Places STATUS / MINI at the user's chosen corner. Stream options never overrides that pick. */
internal object OverlayLayoutPolicy {
	const val TOP_START = 0
	const val TOP_END = 1
	const val BOTTOM_END = 2
	const val BOTTOM_START = 3
	const val DEFAULT_STATUS_CORNER = TOP_END

	/** Dimensions in dp; preserve every line and scroll long content rather than clipping it. */
	data class StatusGeometry(
		val widthDp: Int, val verticalPaddingDp: Int, val horizontalPaddingDp: Int,
		val outerPaddingDp: Int, val columnGutterDp: Int, val twoColumns: Boolean
	)

	fun statusGeometry(size: Int, television: Boolean, availableWidthDp: Int): StatusGeometry {
		val level = size.coerceIn(0, 2)
		val available = availableWidthDp.coerceAtLeast(1)
		val outer = if(television) 4 else 8
		val usable = (available - 2 * outer).coerceAtLeast(1)
		val wide = television && level != 0 && available >= 720
		val width = if(wide) {
			if(level == 2) (available * 0.66f).toInt().coerceAtMost(680)
			else (available * 0.60f).toInt().coerceAtMost(560)
		} else when(level) { 0 -> 208; 2 -> 440; else -> 320 }
		return StatusGeometry(
			widthDp = width.coerceIn(1, usable),
			verticalPaddingDp = when(level) { 0 -> 4; 2 -> 8; else -> 6 },
			horizontalPaddingDp = when(level) { 0 -> 6; 2 -> 10; else -> 8 },
			outerPaddingDp = outer,
			columnGutterDp = 8,
			twoColumns = wide && width >= 400
		)
	}

	/** Controller metrics follow the right column; balance room for their variable number of rows. */
	fun detailedColumnSplit(lineCount: Int): Int {
		val count = lineCount.coerceAtLeast(0)
		return ((count + 6) / 2).coerceAtMost(count)
	}

	fun displayCorner(preferred: Int, panelOpen: Boolean = false): Int {
		// Stream options must not move the overlay off the user's corner.
		return preferred.coerceIn(0, 3)
	}

	fun miniAtTop(corner: Int): Boolean = corner.coerceIn(0, 3) <= TOP_END

	fun miniBand(corner: Int): Int = if(miniAtTop(corner)) TOP_START else BOTTOM_START

	fun sizeLabel(size: Int) = when(size.coerceIn(0, 2)) {
		0 -> "Small"
		2 -> "Large"
		else -> "Medium"
	}

	fun cornerLabel(corner: Int) = when(corner.coerceIn(0, 3)) {
		1 -> "Top right"
		2 -> "Bottom right"
		3 -> "Bottom left"
		else -> "Top left"
	}

	fun miniBandLabel(corner: Int) = if(miniAtTop(corner)) "Top" else "Bottom"

	fun nextSize(size: Int) = (size.coerceIn(0, 2) + 1) % 3
	fun nextCorner(corner: Int) = (corner.coerceIn(0, 3) + 1) % 4
	fun nextMiniBand(corner: Int) = if(miniAtTop(corner)) BOTTOM_START else TOP_START
}
