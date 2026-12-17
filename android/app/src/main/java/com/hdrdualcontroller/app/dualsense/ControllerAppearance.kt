// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

import android.content.Context

internal object ControllerAppearance {
    enum class Colorway { WHITE, MIDNIGHT_BLACK }

    private fun key(edge: Boolean) = if (edge) "edge_colorway" else "dualsense_colorway"

    fun get(context: Context, edge: Boolean): Colorway {
        val prefs = context.getSharedPreferences("controller_appearance", Context.MODE_PRIVATE)
        return runCatching {
            Colorway.valueOf(prefs.getString(key(edge), Colorway.WHITE.name) ?: Colorway.WHITE.name)
        }.getOrDefault(Colorway.WHITE)
    }

    fun set(context: Context, edge: Boolean, colorway: Colorway) {
        context.getSharedPreferences("controller_appearance", Context.MODE_PRIVATE)
            .edit().putString(key(edge), colorway.name).apply()
    }
}
