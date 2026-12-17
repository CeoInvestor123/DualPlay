// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.common

/** A display-only association; never authorizes a connection or changes a saved endpoint. */
internal object ConsoleRouteMatcher {
    data class Local(val name: String?, val ps5: Boolean, val identity: String, val registered: Boolean)
    data class Remote(val name: String?, val ps5: Boolean, val synthetic: Boolean, val enabled: Boolean)

    private fun key(name: String?, ps5: Boolean): Pair<String, Boolean>? =
        name?.trim()?.lowercase(java.util.Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let { it to ps5 }

    /** Locals arrive in availability order. Multiple aliases for one registered MAC are safe;
     * duplicate names across distinct identities, account duplicates and synthetic PS4 entries are not. */
    fun match(locals: List<Local>, remotes: List<Remote>): Map<Int, Int> {
        val result = linkedMapOf<Int, Int>()
        remotes.forEachIndexed { remoteIndex, remote ->
            val k = key(remote.name, remote.ps5) ?: return@forEachIndexed
            if (remote.synthetic || !remote.enabled || !remote.ps5) return@forEachIndexed
            if (remotes.count { key(it.name, it.ps5) == k } != 1) return@forEachIndexed
            val matches = locals.withIndex().filter { key(it.value.name, it.value.ps5) == k }
            if (matches.map { it.value.identity }.distinct().size != 1) return@forEachIndexed
            val chosen = matches.firstOrNull { it.value.registered } ?: return@forEachIndexed
            result[chosen.index] = remoteIndex
        }
        return result
    }
}
