// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.content.Context
import com.hdrdualcontroller.app.dualsense.DualSenseEdge

/** Per-controller shell colour for the photorealistic DualSense / Edge artwork. */
internal object ControllerShellStore
{
	const val PREFS = "firstSinControllerShell"
	const val WHITE = "white"
	const val BLACK = "black"

	fun key(descriptor: String?, name: String?, productId: Int): String
	{
		val desc = descriptor?.trim().orEmpty()
		if(desc.isNotEmpty()) return "d:$desc"
		return "n:${name.orEmpty().trim()}|$productId"
	}

	fun defaultShell(productId: Int, edge: Boolean): String =
		if(edge || productId == DualSenseEdge.PRODUCT_EDGE) BLACK else WHITE

	fun get(context: Context, key: String, productId: Int, edge: Boolean): String
	{
		val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, null)
		return if(stored == WHITE || stored == BLACK) stored else defaultShell(productId, edge)
	}

	fun put(context: Context, key: String, shell: String)
	{
		val value = if(shell == BLACK) BLACK else WHITE
		context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(key, value).apply()
	}
}
