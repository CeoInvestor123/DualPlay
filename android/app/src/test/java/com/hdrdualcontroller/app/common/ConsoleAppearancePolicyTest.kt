package com.hdrdualcontroller.app.common

import org.junit.Assert.assertEquals
import org.junit.Test

class ConsoleAppearancePolicyTest {
	@Test fun displayNamesAreTrimmedAndBounded() {
		assertEquals("Bat-Cave", ConsoleAppearanceStore.sanitizeName("  Bat-Cave  "))
		assertEquals(40, ConsoleAppearanceStore.sanitizeName("x".repeat(80)).length)
	}

	@Test fun psnKeysStaySeparateFromLocalMacKeys() {
		assertEquals("psn:abc", ConsoleAppearanceStore.psnKey("abc"))
	}
}
