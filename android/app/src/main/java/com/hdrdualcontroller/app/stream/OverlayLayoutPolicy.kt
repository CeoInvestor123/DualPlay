// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Places STATUS / MINI at the user's chosen corner. Stream options never overrides that pick. */
internal object OverlayLayoutPolicy {
	const val TOP_START = 0
	const val TOP_END = 1
	const val BOTTOM_END = 2
	const val BOTTOM_START = 3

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
