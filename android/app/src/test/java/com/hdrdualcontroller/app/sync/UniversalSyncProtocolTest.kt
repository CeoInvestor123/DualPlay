// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UniversalSyncProtocolTest
{
	@Test fun pairingCodeIsSixDigitsAndStable()
	{
		val a = UniversalSyncProtocol.pairingCode("device-a")
		val b = UniversalSyncProtocol.pairingCode("device-a")
		assertEquals(6, a.length)
		assertTrue(a.all { it.isDigit() })
		assertEquals(a, b)
	}

	@Test fun serializationRoundTripKeepsPreferenceFields()
	{
		val payload = UniversalSyncProtocol.Payload(
			appearance = mapOf("preset" to "gold", "mode" to "amoled"),
			consoles = mapOf("local:aa.name" to "Bat-Cave"),
			controller = mapOf("profile_playstation" to "EDGE_LEFT_BACK=CROSS"),
			streaming = mapOf("resolution" to "1080p", "fps" to "60")
		)
		val parsed = UniversalSyncProtocol.parse(UniversalSyncProtocol.serialize(payload))
		assertEquals("gold", parsed.appearance["preset"])
		assertEquals("Bat-Cave", parsed.consoles["local:aa.name"])
		assertEquals("EDGE_LEFT_BACK=CROSS", parsed.controller["profile_playstation"])
		assertEquals("1080p", parsed.streaming["resolution"])
	}

	@Test fun secretsAreNeverSerializedOrParsed()
	{
		val dirty = UniversalSyncProtocol.Payload(
			appearance = mapOf("preset" to "purple", "psn_token" to "abc"),
			consoles = mapOf("regist_key" to "ffff", "local:aa.name" to "Cat-Den"),
			controller = mapOf("oauth_secret" to "nope", "profile_playstation" to "CROSS=MOON"),
			streaming = mapOf("refresh_token" to "zzz", "codec" to "h265")
		)
		val filtered = UniversalSyncProtocol.applyToggles(dirty, UniversalSyncProtocol.Toggles())
		val text = UniversalSyncProtocol.serialize(filtered)
		assertFalse(UniversalSyncProtocol.containsSecret(text))
		assertFalse(text.contains("psn_token"))
		assertFalse(text.contains("regist_key"))
		assertFalse(text.contains("oauth_secret"))
		assertFalse(text.contains("refresh_token"))
		val parsed = UniversalSyncProtocol.parse(text + "\nappearance\tpsn_token\tabc")
		assertFalse(parsed.appearance.containsKey("psn_token"))
		assertEquals("purple", parsed.appearance["preset"])
	}

	@Test fun hmacRejectsTampering()
	{
		val body = UniversalSyncProtocol.serialize(UniversalSyncProtocol.Payload(streaming = mapOf("fps" to "60")))
		val mac = UniversalSyncProtocol.hmac("pair-secret", body)
		assertEquals(mac, UniversalSyncProtocol.hmac("pair-secret", body))
		assertTrue(mac != UniversalSyncProtocol.hmac("pair-secret", body + "x"))
	}
}
