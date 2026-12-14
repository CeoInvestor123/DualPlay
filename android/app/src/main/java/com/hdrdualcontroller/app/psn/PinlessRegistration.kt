// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

/**
 * NIXANI v40: PS4 over PSN and automatic (PIN-less) registration. Pure logic, unit tested (PinlessRegistrationTest).
 *
 * PS4 over PSN: Sony's device list (cloudAssistedNavigation clients?platform=PS4) does not return PS4 consoles usable for
 * Remote Play, and the PS4 holepunch path in lib/src/remote/holepunch.c (http_ps4_session_wakeup) does not use a device id: it
 * wakes "the primary PS4" of the account and learns the console's id from the session notification. chiaki-ng desktop
 * therefore shows one synthetic "Main PS4 Console" host with a placeholder duid of 32 'A' bytes (gui/src/qmlbackend.cpp,
 * updatePsnHostsThread). The same placeholder is used here: 64 hex chars, so it passes the JNI duid check in holepunchConnect.
 *
 * Automatic registration: as chiaki-ng 1.9.4 (QmlBackend::autoRegister / finishAutoRegister): a PSN connection to the console
 * with ChiakiConnectInfo.auto_regist set registers over RUDP with the PSN account id (no PIN), the lib sends CHIAKI_EVENT_REGIST
 * with the registered host and then quits. A discovered console qualifies when its name matches a PS5 in the account's PSN
 * list, or (PS4) when it is the primary PS4.
 */
object PinlessRegistration
{
	/** Display name of the synthetic PS4 entry when the account list gives no name (same text as chiaki-ng desktop). */
	const val MAIN_PS4_NAME = "Main PS4 Console"
	/** 32 bytes of 'A' (0x41) as hex, as chiaki-ng desktop. Only used to pass the JNI check; the PS4 path ignores it. */
	val MAIN_PS4_DUID: String = "41".repeat(32)

	fun isMainPs4(console: PsnRemoteConsole) = !console.isPS5 && console.duid == MAIN_PS4_DUID

	/**
	 * The list shown under "Play away from home": every PS5 as returned by PSN, then exactly one PS4 entry (the primary PS4).
	 * PS4 entries from the PSN list are folded into it, because a PS4 connection always goes to the primary PS4; when PSN
	 * returned exactly one PS4 its name is kept.
	 */
	fun withMainPs4(consoles: List<PsnRemoteConsole>): List<PsnRemoteConsole>
	{
		val ps5 = consoles.filter { it.isPS5 }
		val ps4 = consoles.filter { !it.isPS5 }
		val name = ps4.singleOrNull()?.name?.takeIf { it.isNotBlank() && it != "PS4" } ?: MAIN_PS4_NAME
		return ps5 + PsnRemoteConsole(MAIN_PS4_DUID, name, isPS5 = false, remotePlayEnabled = true, synthetic = true)
	}

	private fun norm(name: String?) = name?.trim()?.lowercase() ?: ""

	/**
	 * The PSN console to register a discovered (unregistered) console through, or null when it does not qualify.
	 * PS5: a PS5 with Remote Play enabled whose PSN name equals the discovered name (case and outer spaces ignored).
	 * PS4: the primary PS4 entry (a PS4 can only be reached over PSN as the primary PS4; the registered MAC is checked after).
	 */
	fun findMatch(discoveredName: String?, discoveredIsPS5: Boolean, consoles: List<PsnRemoteConsole>): PsnRemoteConsole?
	{
		if(discoveredIsPS5)
		{
			val n = norm(discoveredName)
			if(n.isEmpty())
				return null
			return consoles.firstOrNull { it.isPS5 && it.remotePlayEnabled && norm(it.name) == n && it.duid.length == 64 }
		}
		return consoles.firstOrNull { isMainPs4(it) }
	}

	/** Discovery host-id (12 hex chars, the console MAC) vs the MAC returned by the registration. Unknown host-id: no match. */
	fun macMatches(discoveredHostId: String?, registeredMac: ByteArray): Boolean
	{
		val id = discoveredHostId?.filter { it.isLetterOrDigit() }?.lowercase() ?: return false
		if(id.length != 12 || registeredMac.size != 6)
			return false
		return id == registeredMac.joinToString("") { "%02x".format(it.toInt() and 0xff) }
	}

	enum class Outcome { SAVED, NOT_MAIN_PS4, WRONG_CONSOLE }

	/** What to do with a registration result for the console the user tapped. Never saves a different console. */
	fun decide(discoveredHostId: String?, discoveredIsPS5: Boolean, registeredMac: ByteArray): Outcome = when
	{
		macMatches(discoveredHostId, registeredMac) -> Outcome.SAVED
		!discoveredIsPS5 -> Outcome.NOT_MAIN_PS4
		else -> Outcome.WRONG_CONSOLE
	}
}
