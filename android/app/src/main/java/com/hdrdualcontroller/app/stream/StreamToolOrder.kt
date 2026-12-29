// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Keeps a saved stream-tool order when the Mini control is added beside Status. */
internal object StreamToolOrder {
	val legacy = listOf("status", "mapping", "break", "lightbar", "pip")
	val current = listOf("status", "mini", "mapping", "break", "lightbar", "pip", "autotune")

	fun resolve(saved: List<String>?): List<String> {
		if(saved.isNullOrEmpty()) return current
		if(saved.size == current.size && saved.toSet() == current.toSet()) return saved
		if(saved.size == legacy.size && saved.toSet() == legacy.toSet()) {
			val inserted = saved.toMutableList()
			val afterStatus = inserted.indexOf("status").let { if(it < 0) 0 else it + 1 }
			inserted.add(afterStatus, "mini")
			inserted.add("autotune")
			return inserted
		}
		val previous = listOf("status", "mini", "mapping", "break", "lightbar", "pip")
		if(saved.size == previous.size && saved.toSet() == previous.toSet()) return saved + "autotune"
		return current
	}
}
