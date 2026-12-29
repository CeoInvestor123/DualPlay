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
		val localHostId: String?
	)
	{
		val localEnabled: Boolean get() = localDiscovered || (localRegistered && !localAddress.isNullOrBlank())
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

	fun merge(locals: List<Local>, remotes: List<Remote>, primaryPs4LocalId: String? = null): List<Card>
	{
		val usedRemote = BooleanArray(remotes.size)
		val cards = ArrayList<Card>()
		// The PSN primary-PS4 route is a placeholder, not a physical console ID.
		// Only an explicit account-scoped user association can attach it.
		val uniqueLocals = locals.distinctBy { it.id }
		val uniqueRemotes = remotes.distinctBy { it.duid }
		if(uniqueRemotes.size != remotes.size) return merge(uniqueLocals, uniqueRemotes, primaryPs4LocalId)
		uniqueLocals.forEach { local ->
			val candidates = remotes.indices.filter { index ->
				val remote = remotes[index]
				!usedRemote[index] && remote.remotePlayEnabled &&
					if(remote.synthetic) !remote.ps5 && !local.ps5 && local.registered && local.id == primaryPs4LocalId
					else matches(local, remote) && uniqueLocals.count { matches(it, remote) } == 1
			}
			val remoteIndex = candidates.singleOrNull()
			val remote = remoteIndex?.let { usedRemote[it] = true; remotes[it] }
			cards += Card(
				id = local.id,
				name = ConsoleDisplayName.prefer(local.name, remote?.name),
				ps5 = local.ps5,
				localRegistered = local.registered,
				localDiscovered = local.discovered,
				localAddress = local.address,
				localReady = local.ready,
				localStandby = local.standby,
				awayAvailable = remote?.remotePlayEnabled == true,
				remoteDuid = remote?.duid,
				localHostId = local.hostId
			)
		}
		remotes.forEachIndexed { index, remote ->
			if(usedRemote[index] || !remote.remotePlayEnabled) return@forEachIndexed
			val knownPs4 = uniqueLocals.filter { !it.ps5 && ConsoleDisplayName.isReal(it.name) }
			val displayName = if(remote.synthetic && knownPs4.size == 1)
				ConsoleDisplayName.prefer(knownPs4.single().name, remote.name)
			else ConsoleDisplayName.prefer(null, remote.name)
			cards += Card(
				id = "psn:" + remote.duid,
				name = displayName,
				ps5 = remote.ps5,
				localRegistered = false,
				localDiscovered = false,
				localAddress = null,
				localReady = false,
				localStandby = false,
				awayAvailable = true,
				remoteDuid = remote.duid,
				localHostId = null
			)
		}
		return cards
	}

	fun matches(local: Local, remote: Remote): Boolean
	{
		if(local.ps5 != remote.ps5 || remote.synthetic) return false
		val localId = local.hostId?.trim()?.lowercase(Locale.ROOT).orEmpty()
		val remoteId = remote.duid.trim().lowercase(Locale.ROOT)
		if(localId.isNotEmpty() && remoteId.isNotEmpty() && localId == remoteId)
			return true
		val localName = local.name.trim().lowercase(Locale.ROOT)
		val remoteName = remote.name.trim().lowercase(Locale.ROOT)
		return localName.isNotEmpty() && localName == remoteName
	}
}
