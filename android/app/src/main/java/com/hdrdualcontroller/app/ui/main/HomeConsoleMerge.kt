// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

import java.util.Locale

/**
 * One Home carousel card per physical console. Local registered hosts, LAN
 * discoveries, and PSN Away entries merge by host ID, then by case-insensitive
 * name plus PS4/PS5 type.
 */
internal object HomeConsoleMerge
{
	data class Local(
		val id: String,
		val hostId: String?,
		val name: String,
		val ps5: Boolean,
		val registered: Boolean,
		val discovered: Boolean,
		val address: String?,
		val ready: Boolean,
		val standby: Boolean
	)

	data class Remote(
		val duid: String,
		val name: String,
		val ps5: Boolean,
		val remotePlayEnabled: Boolean,
		val synthetic: Boolean = false
	)

	data class Card(
		val id: String,
		val name: String,
		val ps5: Boolean,
		val localRegistered: Boolean,
		val localDiscovered: Boolean,
		val localAddress: String?,
		val localReady: Boolean,
		val localStandby: Boolean,
		val awayAvailable: Boolean,
		val remoteDuid: String?,
		val localHostId: String?,
		val awayPrimaryPs4: Boolean = false
	)
	{
		val localEnabled: Boolean get() = localRegistered || localDiscovered
		val notRegistered: Boolean get() = localDiscovered && !localRegistered
		fun localStatusLine(): String
		{
			val state = when
			{
				localReady -> "Ready"
				localStandby -> "Standby"
				localDiscovered -> "On local network"
				localRegistered -> "Registered"
				else -> "Not on this Wi-Fi"
			}
			val ip = localAddress?.takeIf { it.isNotBlank() }
			return if(ip != null) "$state · $ip" else state
		}
		fun localDisabledReason(): String? =
			if(localEnabled) null
			else if(awayAvailable) "Local is unavailable: this console is not registered or discovered on the current Wi-Fi."
			else "Local is unavailable: connect this device to the console Wi-Fi or register the console."
	}

	fun merge(locals: List<Local>, remotes: List<Remote>): List<Card>
	{
		// Registered and discovered aliases with the same stable UI identity must not
		// produce duplicate Compose keys or consume a remote route twice.
		val uniqueLocals = locals.groupBy { it.ps5 to it.id }.values.map { aliases ->
			val preferred = aliases.firstOrNull { it.ready } ?: aliases.firstOrNull { it.standby } ?: aliases.first()
			preferred.copy(registered = aliases.any { it.registered }, discovered = aliases.any { it.discovered })
		}
		val uniqueRemotes = remotes.distinctBy { it.ps5 to it.duid.trim().lowercase(Locale.ROOT) }
		val usedRemote = BooleanArray(uniqueRemotes.size)
		val cards = ArrayList<Card>()
		uniqueLocals.forEach { local ->
			val eligible = uniqueRemotes.indices.filter { index ->
				!usedRemote[index] && uniqueRemotes[index].remotePlayEnabled
			}
			val exact = eligible.filter { index ->
				val remote = uniqueRemotes[index]
				!remote.synthetic && matches(local, remote) && uniqueLocals.count { matches(it, remote) } == 1
			}
			// PSN's synthetic PS4 route targets the account's primary PS4, not a
			// particular MAC. Group it with the only known registered PS4 for presentation
			// while explicitly labelling Away as Primary PS4. Keep it separate if ambiguous.
			val primary = eligible.filter { index ->
				val remote = uniqueRemotes[index]
				remote.synthetic && !remote.ps5 && !local.ps5 && local.registered &&
					uniqueLocals.count { !it.ps5 } == 1
			}
			val remoteIndex = exact.singleOrNull() ?: primary.singleOrNull()
			val remote = remoteIndex?.let { usedRemote[it] = true; uniqueRemotes[it] }
			cards += Card(
				id = local.id,
				name = local.name.ifBlank { remote?.name ?: "Console" },
				ps5 = local.ps5,
				localRegistered = local.registered,
				localDiscovered = local.discovered,
				localAddress = local.address,
				localReady = local.ready,
				localStandby = local.standby,
				awayAvailable = remote?.remotePlayEnabled == true,
				remoteDuid = remote?.duid,
				localHostId = local.hostId,
				awayPrimaryPs4 = remote?.let { it.synthetic && !it.ps5 } == true
			)
		}
		uniqueRemotes.forEachIndexed { index, remote ->
			if(usedRemote[index] || !remote.remotePlayEnabled) return@forEachIndexed
			cards += Card(
				id = "psn:" + remote.duid,
				name = remote.name.ifBlank { "Console" },
				ps5 = remote.ps5,
				localRegistered = false,
				localDiscovered = false,
				localAddress = null,
				localReady = false,
				localStandby = false,
				awayAvailable = true,
				remoteDuid = remote.duid,
				localHostId = null,
				awayPrimaryPs4 = remote.synthetic && !remote.ps5
			)
		}
		return cards
	}

	fun matches(local: Local, remote: Remote): Boolean
	{
		if(local.ps5 != remote.ps5) return false
		val localId = local.hostId?.trim()?.lowercase(Locale.ROOT).orEmpty()
		val remoteId = remote.duid.trim().lowercase(Locale.ROOT)
		if(localId.isNotEmpty() && remoteId.isNotEmpty() && localId == remoteId)
			return true
		val localName = local.name.trim().lowercase(Locale.ROOT)
		val remoteName = remote.name.trim().lowercase(Locale.ROOT)
		return localName.isNotEmpty() && localName == remoteName
	}
}
