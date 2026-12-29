// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.main.MainActivity

/** Google TV / launcher shortcuts for consoles the user asked to show on the home screen. */
object ConsoleShortcuts
{
	fun publish(context: Context, consoles: List<Pair<String, String>>)
	{
		val shortcuts = consoles.take(4).map { (id, name) ->
			ShortcutInfoCompat.Builder(context, "console-$id")
				.setShortLabel(name)
				.setLongLabel(name)
				.setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
				.setIntent(Intent(context, MainActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("console_id", id))
				.build()
		}
		runCatching { ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts) }
	}
}
