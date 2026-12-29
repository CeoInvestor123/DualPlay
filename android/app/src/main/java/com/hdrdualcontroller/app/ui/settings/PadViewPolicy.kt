// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import com.hdrdualcontroller.app.input.MapSource

/** DualSense Live camera angle. Front is the idle rest pose. */
internal enum class PadView { FRONT, SHOULDERS, REAR }

internal object PadViewPolicy
{
	const val IDLE_RETURN_MS = 1500L

	fun viewFor(source: MapSource?): PadView = when(source)
	{
		MapSource.L1, MapSource.R1, MapSource.L2, MapSource.R2 -> PadView.SHOULDERS
		MapSource.EDGE_LEFT_BACK, MapSource.EDGE_RIGHT_BACK,
		MapSource.EDGE_LEFT_FN, MapSource.EDGE_RIGHT_FN -> PadView.REAR
		else -> PadView.FRONT
	}

	fun viewForPressed(pressed: Collection<MapSource>): PadView
	{
		pressed.firstOrNull { viewFor(it) == PadView.REAR }?.let { return PadView.REAR }
		pressed.firstOrNull { viewFor(it) == PadView.SHOULDERS }?.let { return PadView.SHOULDERS }
		return PadView.FRONT
	}
}
