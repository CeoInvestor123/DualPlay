// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

/**
 * Presentation-only grouping for First Sin's unified console cards.
 * Existing registrations and connection endpoints remain unchanged.
 */
data class UnifiedConsole(
    val identity: String,
    val name: String?,
    val isPS5: Boolean,
    val local: DiscoveredDisplayHost?,
    val away: DisplayHost?
) {
    val isLocalAvailable: Boolean get() = local != null
    val isAwayConfigured: Boolean get() = away != null
}

object UnifiedConsoleOrganizer {
    /**
     * Only verified registered MAC identities are merged. An unregistered
     * discovery entry stays separate rather than risking a name-based merge.
     * The existing manual endpoint is retained as the Away action target.
     */
    fun organize(hosts: List<DisplayHost>): List<UnifiedConsole> {
        val groups = linkedMapOf<String, MutableList<DisplayHost>>()
        hosts.forEachIndexed { index, host ->
            val registered = host.registeredHost
            val key = if (registered != null)
                "registered:${registered.serverMac}"
            else
                "unregistered:$index"
            groups.getOrPut(key) { mutableListOf() }.add(host)
        }
        return groups.map { (key, entries) ->
            val local = entries.filterIsInstance<DiscoveredDisplayHost>().firstOrNull()
            val away = entries.filterIsInstance<ManualDisplayHost>().firstOrNull()
            val primary = local ?: away ?: entries.first()
            UnifiedConsole(
                identity = key,
                name = primary.name,
                isPS5 = primary.isPS5,
                local = local,
                away = away
            )
        }.sortedWith(
            compareByDescending<UnifiedConsole> { it.isLocalAvailable }
                .thenBy { it.name.orEmpty().lowercase() }
                .thenBy { it.identity }
        )
    }
}
