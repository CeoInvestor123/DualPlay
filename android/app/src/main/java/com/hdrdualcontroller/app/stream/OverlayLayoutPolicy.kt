// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Places STATUS / MINI so they stay readable while Stream options is open. */
internal object OverlayLayoutPolicy {
	const val TOP_START = 0
	const val TOP_END = 1
	const val BOTTOM_END = 2
	const val BOTTOM_START = 3

	fun displayCorner(preferred: Int, panelOpen: Boolean): Int {
		val corner = preferred.coerceIn(0, 3)
		if(!panelOpen) return corner
		// Stream options sits on the lower half and often covers the left edge.
		// Keep telemetry on the top-right while the pane is open.
		return if(corner == TOP_END || corner == BOTTOM_END) TOP_END else TOP_END
	}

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

	fun nextSize(size: Int) = (size.coerceIn(0, 2) + 1) % 3
	fun nextCorner(corner: Int) = (corner.coerceIn(0, 3) + 1) % 4
}
