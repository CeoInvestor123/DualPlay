// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PinlessRegistrationTest
{
	// Synthetic device ids, not from any real account.
	private val ps5Duid = "ab".repeat(32)
	private val ps5 = PsnRemoteConsole(ps5Duid, "PS5-123", isPS5 = true, remotePlayEnabled = true)

	@Test
	fun placeholderDuidPassesTheJniCheck()
	{
		val d = PinlessRegistration.MAIN_PS4_DUID
		assertEquals(64, d.length)
		assertTrue(d.all { it in "0123456789abcdef" })
		assertEquals("41", d.substring(0, 2))
	}

	@Test
	fun mainPs4IsAlwaysAddedOnce()
	{
		val list = PinlessRegistration.withMainPs4(listOf(ps5))
		assertEquals(2, list.size)
		assertEquals(ps5, list[0])
		val ps4 = list[1]
		assertFalse(ps4.isPS5)
		assertTrue(ps4.synthetic)
		assertTrue(PinlessRegistration.isMainPs4(ps4))
		assertEquals(PinlessRegistration.MAIN_PS4_NAME, ps4.name)
		assertEquals(1, PinlessRegistration.withMainPs4(emptyList()).size)
	}

	@Test
	fun ps4EntriesFromPsnFoldIntoTheMainEntry()
	{
		val one = PinlessRegistration.withMainPs4(listOf(ps5, PsnRemoteConsole("cd".repeat(32), "Living room PS4", false, true)))
		assertEquals(2, one.size)
		assertEquals("Living room PS4", one[1].name)
		assertEquals(PinlessRegistration.MAIN_PS4_DUID, one[1].duid)
		val two = PinlessRegistration.withMainPs4(listOf(PsnRemoteConsole("cd".repeat(32), "A", false, true), PsnRemoteConsole("ef".repeat(32), "B", false, true)))
		assertEquals(1, two.size)
		assertEquals(PinlessRegistration.MAIN_PS4_NAME, two[0].name)
	}

	@Test
	fun ps5MatchesByNameOnly()
	{
		val list = PinlessRegistration.withMainPs4(listOf(ps5))
		assertEquals(ps5, PinlessRegistration.findMatch(" ps5-123 ", true, list))
		assertNull(PinlessRegistration.findMatch("PS5-999", true, list))
		assertNull(PinlessRegistration.findMatch(null, true, list))
		val off = listOf(ps5.copy(remotePlayEnabled = false))
		assertNull(PinlessRegistration.findMatch("PS5-123", true, off))
	}

	@Test
	fun ps4MatchesTheMainPs4Entry()
	{
		val list = PinlessRegistration.withMainPs4(listOf(ps5))
		assertTrue(PinlessRegistration.isMainPs4(PinlessRegistration.findMatch("PS4-555", false, list)!!))
		assertNull(PinlessRegistration.findMatch("PS4-555", false, listOf(ps5)))
	}

	@Test
	fun macComparison()
	{
		val mac = byteArrayOf(0x00, 0x1a.toByte(), 0x2b, 0x3c, 0x4d, 0xfe.toByte())
		assertTrue(PinlessRegistration.macMatches("001A2B3C4DFE", mac))
		assertTrue(PinlessRegistration.macMatches("00:1a:2b:3c:4d:fe", mac))
		assertFalse(PinlessRegistration.macMatches("001A2B3C4DFF", mac))
		assertFalse(PinlessRegistration.macMatches(null, mac))
		assertFalse(PinlessRegistration.macMatches("001A2B", mac))
	}

	@Test
	fun decideNeverSavesAnotherConsole()
	{
		val mac = byteArrayOf(1, 2, 3, 4, 5, 6)
		assertEquals(PinlessRegistration.Outcome.SAVED, PinlessRegistration.decide("010203040506", false, mac))
		assertEquals(PinlessRegistration.Outcome.NOT_MAIN_PS4, PinlessRegistration.decide("0102030405ff", false, mac))
		assertEquals(PinlessRegistration.Outcome.WRONG_CONSOLE, PinlessRegistration.decide("0102030405ff", true, mac))
	}
}
