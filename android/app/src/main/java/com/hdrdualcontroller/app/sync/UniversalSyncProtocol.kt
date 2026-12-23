// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.sync

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Local Wi-Fi preference sync. Secrets never enter a payload. */
internal object UniversalSyncProtocol
{
	const val SERVICE_TYPE = "_firstsin._tcp."
	const val PORT = 41759
	const val UDP_PORT = 41760
	const val MAGIC = "FS44SYNC"

	val SECRET_MARKERS = listOf(
		"token", "oauth", "secret", "cookie", "password", "pin", "regist",
		"morning", "rp_key", "rpkey", "account", "refresh", "auth", "credential"
	)

	data class Toggles(
		val appearance: Boolean = true,
		val consoles: Boolean = true,
		val controller: Boolean = true,
		val streaming: Boolean = true
	)

	data class Payload(
		val appearance: Map<String, String> = emptyMap(),
		val consoles: Map<String, String> = emptyMap(),
		val controller: Map<String, String> = emptyMap(),
		val streaming: Map<String, String> = emptyMap()
	)

	fun pairingCode(seed: String): String
	{
		val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
		val n = ((digest[0].toInt() and 0xff) shl 16) or ((digest[1].toInt() and 0xff) shl 8) or (digest[2].toInt() and 0xff)
		return "%06d".format(n % 1_000_000)
	}

	fun hmac(secret: String, body: String): String
	{
		val mac = Mac.getInstance("HmacSHA256")
		mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
		return mac.doFinal(body.toByteArray()).joinToString("") { "%02x".format(it) }
	}

	fun isSecretKey(key: String): Boolean
	{
		val lower = key.lowercase()
		return SECRET_MARKERS.any { lower.contains(it) }
	}

	fun filterSecrets(values: Map<String, String>): Map<String, String> =
		values.filterKeys { !isSecretKey(it) }.filterValues { value ->
			SECRET_MARKERS.none { value.lowercase().contains(it) && value.length > 24 }
		}

	fun applyToggles(payload: Payload, toggles: Toggles) = Payload(
		appearance = if(toggles.appearance) filterSecrets(payload.appearance) else emptyMap(),
		consoles = if(toggles.consoles) filterSecrets(payload.consoles) else emptyMap(),
		controller = if(toggles.controller) filterSecrets(payload.controller) else emptyMap(),
		streaming = if(toggles.streaming) filterSecrets(payload.streaming) else emptyMap()
	)

	fun serialize(payload: Payload): String
	{
		fun block(name: String, map: Map<String, String>) =
			map.entries.joinToString("\n") { "$name\t${it.key}\t${it.value.replace("\n", " ")}" }
		return listOf(
			MAGIC,
			block("appearance", filterSecrets(payload.appearance)),
			block("consoles", filterSecrets(payload.consoles)),
			block("controller", filterSecrets(payload.controller)),
			block("streaming", filterSecrets(payload.streaming))
		).filter { it.isNotBlank() }.joinToString("\n")
	}

	fun parse(text: String): Payload
	{
		val appearance = linkedMapOf<String, String>()
		val consoles = linkedMapOf<String, String>()
		val controller = linkedMapOf<String, String>()
		val streaming = linkedMapOf<String, String>()
		text.lineSequence().forEach { line ->
			val parts = line.split('\t')
			if(parts.size < 3) return@forEach
			if(isSecretKey(parts[1])) return@forEach
			when(parts[0])
			{
				"appearance" -> appearance[parts[1]] = parts[2]
				"consoles" -> consoles[parts[1]] = parts[2]
				"controller" -> controller[parts[1]] = parts[2]
				"streaming" -> streaming[parts[1]] = parts[2]
			}
		}
		return Payload(appearance, consoles, controller, streaming)
	}

	fun containsSecret(serialized: String): Boolean
	{
		val lower = serialized.lowercase()
		return SECRET_MARKERS.any { marker ->
			lower.lineSequence().any { line ->
				val parts = line.split('\t')
				parts.size >= 2 && parts[1].contains(marker)
			}
		}
	}
}
