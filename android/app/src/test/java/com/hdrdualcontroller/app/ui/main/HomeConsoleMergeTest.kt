package com.hdrdualcontroller.app.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeConsoleMergeTest
{
	private val catLan = HomeConsoleMerge.Local(
		id = "lan:cat", hostId = "AABBCC", name = "Cat-Den", ps5 = true,
		registered = false, discovered = true, address = "192.168.4.21", ready = true, standby = false)
	private val blueLan = HomeConsoleMerge.Local(
		id = "lan:blue", hostId = "DDEEFF", name = "BLUE-LOCK", ps5 = false,
		registered = false, discovered = true, address = "192.168.4.22", ready = false, standby = true)
	private val catAway = HomeConsoleMerge.Remote("duid-cat", "cat-den", true, true)
	private val blueAway = HomeConsoleMerge.Remote("duid-blue", "BLUE-LOCK", false, true)
	private val mainPs4 = HomeConsoleMerge.Remote("duid-main", "Main PS4 Console", false, true)

	@Test fun discoveredLanAndPsnAwayMergeIntoOneCard()
	{
		val cards = HomeConsoleMerge.merge(listOf(catLan, blueLan), listOf(catAway, blueAway, mainPs4))
		assertEquals(3, cards.size)
		val cat = cards.first { it.name.equals("Cat-Den", true) }
		assertTrue(cat.localDiscovered)
		assertTrue(cat.awayAvailable)
		assertEquals("192.168.4.21", cat.localAddress)
		assertEquals("Ready · 192.168.4.21", cat.localStatusLine())
		assertTrue(cat.notRegistered)
		val blue = cards.first { it.name.equals("BLUE-LOCK", true) }
		assertEquals("Standby · 192.168.4.22", blue.localStatusLine())
		assertEquals(1, cards.count { it.name.equals("Cat-Den", true) })
	}

	@Test fun localButtonStaysEnabledForDiscoveredUnregisteredConsole()
	{
		val cards = HomeConsoleMerge.merge(listOf(catLan), listOf(catAway))
		assertEquals(1, cards.size)
		assertTrue(cards[0].localEnabled)
		assertFalse(cards[0].localRegistered)
		assertTrue(cards[0].notRegistered)
	}

	@Test fun localButtonDisablesOnlyWhenNeitherRegisteredNorDiscovered()
	{
		val cards = HomeConsoleMerge.merge(emptyList(), listOf(mainPs4))
		assertEquals(1, cards.size)
		assertFalse(cards[0].localEnabled)
		assertTrue(cards[0].awayAvailable)
		assertTrue(cards[0].localDisabledReason()!!.contains("not registered or discovered"))
	}

	@Test fun hostIdMatchBeatsNameCollisionAcrossTypes()
	{
		val ps4 = catLan.copy(ps5 = false, name = "Cat-Den")
		assertFalse(HomeConsoleMerge.matches(ps4, catAway))
		assertTrue(HomeConsoleMerge.matches(catLan, catAway))
	}
	@Test fun duplicateLocalAliasesShareOneCard()
	{
		val cards = HomeConsoleMerge.merge(listOf(blueLan, blueLan.copy(registered = true, discovered = false)), listOf(blueAway))
		assertEquals(1, cards.size)
		assertTrue(cards.single().localRegistered)
		assertTrue(cards.single().localDiscovered)
		assertTrue(cards.single().awayAvailable)
	}

	@Test fun primaryPs4RouteGroupedOnlyForSingleRegisteredPs4()
	{
		val primary = mainPs4.copy(synthetic = true)
		val registered = blueLan.copy(registered = true)
		val cards = HomeConsoleMerge.merge(listOf(registered), listOf(primary))
		assertEquals(1, cards.size)
		assertTrue(cards.single().awayPrimaryPs4)
		assertEquals(primary.duid, cards.single().remoteDuid)
		val second = registered.copy(id = "lan:second", name = "Second PS4")
		assertEquals(3, HomeConsoleMerge.merge(listOf(registered, second), listOf(primary)).size)
	}

	@Test fun ambiguousNamesAreNotPaired()
	{
		val second = catLan.copy(id = "lan:second", hostId = "112233")
		assertEquals(3, HomeConsoleMerge.merge(listOf(catLan, second), listOf(catAway)).size)
	}
}
