// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** TV D-pad reorder for Stream options tool chips. */
internal object StreamToolReorder {
	fun move(order: List<String>, id: String, delta: Int): List<String> {
		val from = order.indexOf(id)
		if(from < 0 || delta == 0) return order
		val to = (from + delta).coerceIn(0, order.lastIndex)
		if(to == from) return order
		val next = order.toMutableList()
		next.removeAt(from)
		next.add(to, id)
		return next
	}
}
