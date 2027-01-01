// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.stream

internal enum class StreamOptionsSection { QUICK, PICTURE, AUDIO, COLOR, TIMING, SLEEP, DISCONNECT, MORE }

/** Lets TV Back leave Picture size / diagnostics without closing the whole stream page. */
internal object StreamOptionsNav
{
	@Volatile var nested: Boolean = false
	@Volatile var onBack: (() -> Boolean)? = null

	fun stepBack(): Boolean
	{
		if(!nested) return false
		return onBack?.invoke() == true
	}
}
