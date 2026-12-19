// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

/** Numbered console legend and Local-first ordering for Home. */
internal object HomeConsolePolicy {
	data class Entry(val id: String, val name: String, val local: Boolean, val ps5: Boolean)

	fun numbered(entries: List<Entry>): List<Pair<Int, Entry>> =
		entries.mapIndexed { index, entry -> (index + 1) to entry }

	fun legendLabel(number: Int, name: String): String {
		val trimmed = name.trim().ifBlank { "Console" }
		return "$number  $trimmed"
	}

	fun sort(entries: List<Entry>, localFirst: Boolean): List<Entry> {
		if(!localFirst) return entries.sortedWith(compareByDescending<Entry> { !it.local }.thenBy { it.name.lowercase() })
		return entries.sortedWith(compareByDescending<Entry> { it.local }.thenBy { it.name.lowercase() })
	}

	fun columns(widthDp: Int): Int = when {
		widthDp >= 1200 -> 4
		widthDp >= 800 -> 3
		else -> 2
	}

	fun routeCaption(name: String, local: Boolean): String =
		name.trim().ifBlank { "Console" } + if(local) " · Local" else " · Remote"
}
