package com.hdrdualcontroller.app.ui.theme

import org.junit.Assert.*
import org.junit.Test

class AppearanceResolverTest {
	@Test fun defaultPresetIsBlackAndPurpleDark() {
		val palette = AppearanceResolver.resolve(AppearanceSettings.DEFAULT, systemDark = true)
		assertEquals(0xFF090A14.toInt(), palette.background)
		assertEquals(0xFFA78BFA.toInt(), palette.primaryAccent)
		assertFalse(palette.lightSurfaces)
		assertTrue(AppearanceContrast.ratio(palette.text, palette.background) >= AppearanceContrast.MIN_TEXT)
	}

	@Test fun namedPresetsKeepReadableText() {
		for(preset in ThemePreset.values()) {
			for(mode in DisplayMode.values()) {
				val palette = AppearanceResolver.resolve(AppearanceSettings(preset, mode), systemDark = true)
				assertTrue("$preset $mode background", AppearanceContrast.ratio(palette.text, palette.background) >= AppearanceContrast.MIN_TEXT)
				assertTrue("$preset $mode card", AppearanceContrast.ratio(palette.text, palette.card) >= AppearanceContrast.MIN_TEXT)
				assertTrue("$preset $mode button", AppearanceContrast.ratio(palette.onButton, palette.button) >= AppearanceContrast.MIN_TEXT)
				assertTrue("$preset $mode nav", AppearanceContrast.ratio(palette.onNavigation, palette.navigation) >= AppearanceContrast.MIN_TEXT)
			}
		}
	}

	@Test fun amoledAndPureBlackUseTrueBlackBackground() {
		val amoled = AppearanceResolver.resolve(AppearanceSettings(ThemePreset.BLACK_PURPLE, DisplayMode.AMOLED), true)
		assertEquals(0xFF000000.toInt(), amoled.background)
		val pure = AppearanceResolver.resolve(AppearanceSettings(ThemePreset.PURE_BLACK, DisplayMode.DARK), true)
		assertEquals(0xFF000000.toInt(), pure.background)
	}

	@Test fun lightAndSystemModesResolveSurfaces() {
		val light = AppearanceResolver.resolve(AppearanceSettings(ThemePreset.BLACK_GOLD, DisplayMode.LIGHT), systemDark = true)
		assertTrue(light.lightSurfaces)
		assertTrue(AppearanceContrast.luminance(light.background) > 0.5)
		val systemLight = AppearanceResolver.resolve(AppearanceSettings(mode = DisplayMode.SYSTEM), systemDark = false)
		assertTrue(systemLight.lightSurfaces)
		val systemDark = AppearanceResolver.resolve(AppearanceSettings(mode = DisplayMode.SYSTEM), systemDark = true)
		assertFalse(systemDark.lightSurfaces)
	}

	@Test fun customUnreadableTextIsRepaired() {
		val settings = AppearanceSettings(
			preset = ThemePreset.CUSTOM,
			mode = DisplayMode.DARK,
			custom = mapOf(
				ColorRole.MAIN_BACKGROUND to 0xFF111111.toInt(),
				ColorRole.TEXT to 0xFF1A1A1A.toInt(),
				ColorRole.CARD to 0xFF101010.toInt(),
				ColorRole.BUTTON to 0xFF222222.toInt(),
				ColorRole.NAVIGATION to 0xFF000000.toInt()
			)
		)
		val palette = AppearanceResolver.resolve(settings, true)
		assertTrue(palette.contrastAdjusted)
		assertTrue(AppearanceContrast.ratio(palette.text, palette.background) >= AppearanceContrast.MIN_TEXT)
		assertTrue(AppearanceContrast.ratio(palette.text, palette.card) >= AppearanceContrast.MIN_TEXT)
		assertNotEquals(0xFF1A1A1A.toInt(), palette.text)
	}

	@Test fun hexParserAcceptsRgbAndRejectsJunk() {
		assertEquals(0xFFA78BFA.toInt(), AppearanceContrast.parseHex("#A78BFA"))
		assertEquals(0xFF112233.toInt(), AppearanceContrast.parseHex("112233"))
		assertNull(AppearanceContrast.parseHex("nope"))
		assertEquals("#A78BFA", AppearanceContrast.toHex(0xFFA78BFA.toInt()))
	}

	@Test fun goldAndYellowPresetsUseDistinctAccents() {
		val gold = AppearanceResolver.resolve(AppearanceSettings(ThemePreset.BLACK_GOLD, DisplayMode.DARK), true)
		val yellow = AppearanceResolver.resolve(AppearanceSettings(ThemePreset.YELLOW_RED, DisplayMode.DARK), true)
		assertEquals(0xFFE8C547.toInt(), gold.primaryAccent)
		assertEquals(0xFFFFD60A.toInt(), yellow.primaryAccent)
		assertEquals(0xFFE11D2E.toInt(), yellow.button)
	}
}
