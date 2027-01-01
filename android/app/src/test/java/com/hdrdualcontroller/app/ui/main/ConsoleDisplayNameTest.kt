package com.hdrdualcontroller.app.ui.main

import org.junit.Assert.assertEquals
import org.junit.Test

class ConsoleDisplayNameTest
{
	@Test fun prefersRegisteredNicknameOverPlaceholder()
	{
		assertEquals("BLUE-LOCK", ConsoleDisplayName.prefer("BLUE-LOCK", "Main PS4 Console"))
        assertEquals("Blue Lock", ConsoleDisplayName.prefer("Main", "Blue Lock"))
        assertEquals("My PS4", ConsoleDisplayName.prefer("My PS4", "Blue Lock"))
		assertEquals("BLUE-LOCK", ConsoleDisplayName.prefer(null, "BLUE-LOCK"))
		assertEquals("Main PS4 Console", ConsoleDisplayName.prefer(null, "Main PS4 Console"))
	}
}
