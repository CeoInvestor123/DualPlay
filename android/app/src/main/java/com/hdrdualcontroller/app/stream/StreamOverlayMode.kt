// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Full status overlay, compact Mini readout, or hidden. */
enum class StreamOverlayMode {
	OFF, FULL, MINI;

	companion object {
		fun from(overlayOn: Boolean, mini: Boolean): StreamOverlayMode = when {
			!overlayOn -> OFF
			mini -> MINI
			else -> FULL
		}
	}

	fun overlayOn() = this != OFF
	fun mini() = this == MINI

	/** Inverse of [from]: Mini is stored only while the overlay is on. */
	fun storedFlags(): Pair<Boolean, Boolean> = overlayOn() to mini()

	/** Status chip: Off/Mini -> Full, Full -> Off. */
	fun toggleStatus(): StreamOverlayMode = if(this == FULL) OFF else FULL

	/** Mini chip: Off/Full -> Mini, Mini -> Off. */
	fun toggleMini(): StreamOverlayMode = if(this == MINI) OFF else MINI
}
