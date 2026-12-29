package com.hdrdualcontroller.app.stream

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XrExternalDisplayPolicyTest
{
	@Test fun externalDisplayCanEnableXrWhenAutoExternalIsOn()
	{
		assertTrue(XrGlassesPolicy.enabled(false, true, "Built-in", false, listOf("HDMI Screen"), autoExternal = true, externalDisplay = true))
		assertFalse(XrGlassesPolicy.enabled(false, true, "Built-in", false, listOf("HDMI Screen"), autoExternal = false, externalDisplay = true))
		assertFalse(XrGlassesPolicy.enabled(false, true, "RayNeo Pocket TV Pro", true, emptyList(), autoExternal = true, externalDisplay = false))
	}
}
