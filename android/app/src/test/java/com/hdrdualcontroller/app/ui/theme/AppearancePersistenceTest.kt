package com.hdrdualcontroller.app.ui.theme

import org.junit.Assert.*
import org.junit.Test

class AppearancePersistenceTest {
	@Test fun customColorsRoundTripWithoutDroppingPresetOrMode() {
		val original = AppearanceSettings(
			preset = ThemePreset.CUSTOM,
			mode = DisplayMode.AMOLED,
			custom = mapOf(
				ColorRole.MAIN_BACKGROUND to 0xFF000000.toInt(),
				ColorRole.PRIMARY_ACCENT to 0xFFE8C547.toInt(),
				ColorRole.TEXT to 0xFFF4F4F5.toInt(),
				ColorRole.OVERLAY to 0xE6000000.toInt()
			)
		)
		val decoded = AppearancePersistence.decode(AppearancePersistence.encode(original))
		assertEquals(original.preset, decoded.preset)
		assertEquals(original.mode, decoded.mode)
		assertEquals(original.custom, decoded.custom)
	}

	@Test fun missingValuesRestoreTheOriginalFirstSinDefaults() {
		val decoded = AppearancePersistence.decode(emptyMap())
		assertEquals(ThemePreset.BLACK_PURPLE, decoded.preset)
		assertEquals(DisplayMode.DARK, decoded.mode)
		assertTrue(decoded.custom.isEmpty())
	}

	@Test fun resetSnapshotMatchesDefaultAppearance() {
		assertEquals(AppearanceSettings.DEFAULT, AppearancePersistence.decode(AppearancePersistence.encode(AppearanceSettings.DEFAULT)))
	}
}
