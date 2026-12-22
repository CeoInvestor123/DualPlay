// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.theme

/** Named First Sin palettes. BLACK_PURPLE is the original default. */
enum class ThemePreset(val id: String, val label: String)
{
	BLACK_PURPLE("black_purple", "Black and Purple"),
	BLACK_GOLD("black_gold", "Black and Gold"),
	YELLOW_RED("yellow_red", "Yellow and Red"),
	PURE_BLACK("pure_black", "Pure Black (AMOLED)"),
	CUSTOM("custom", "Custom Theme");

	companion object
	{
		fun fromId(id: String?): ThemePreset =
			values().firstOrNull { it.id == id } ?: BLACK_PURPLE
	}
}

enum class DisplayMode(val id: String, val label: String)
{
	SYSTEM("system", "System Default"),
	LIGHT("light", "Light Mode"),
	DARK("dark", "Dark Mode"),
	AMOLED("amoled", "AMOLED Black Mode");

	companion object
	{
		fun fromId(id: String?): DisplayMode =
			values().firstOrNull { it.id == id } ?: DARK
	}
}

enum class ColorRole(val id: String, val label: String)
{
	MAIN_BACKGROUND("main_background", "Main background"),
	SECONDARY_BACKGROUND("secondary_background", "Secondary background"),
	PRIMARY_ACCENT("primary_accent", "Primary accent"),
	SECONDARY_ACCENT("secondary_accent", "Secondary accent"),
	BUTTON("button", "Buttons"),
	SELECTED("selected", "Selected items"),
	NAVIGATION("navigation", "Navigation bar"),
	TEXT("text", "Text"),
	CARD("card", "Cards"),
	OVERLAY("overlay", "Controller overlay");

	companion object
	{
		fun fromId(id: String?): ColorRole? = values().firstOrNull { it.id == id }
	}
}

data class AppearanceSettings(
	val preset: ThemePreset = ThemePreset.BLACK_PURPLE,
	val mode: DisplayMode = DisplayMode.DARK,
	val custom: Map<ColorRole, Int> = emptyMap()
)
{
	fun withCustom(role: ColorRole, argb: Int) = copy(
		preset = ThemePreset.CUSTOM,
		custom = custom + (role to (argb or 0xFF000000.toInt()))
	)

	companion object
	{
		val DEFAULT = AppearanceSettings()
	}
}

/** Resolved ARGB palette after preset, display mode, custom overrides, and contrast repair. */
data class AppearancePalette(
	val background: Int,
	val secondaryBackground: Int,
	val primaryAccent: Int,
	val secondaryAccent: Int,
	val button: Int,
	val onButton: Int,
	val selected: Int,
	val onSelected: Int,
	val navigation: Int,
	val onNavigation: Int,
	val text: Int,
	val textMuted: Int,
	val card: Int,
	val overlay: Int,
	val onOverlay: Int,
	val outline: Int,
	val hairline: Int,
	val error: Int,
	val ready: Int,
	val standby: Int,
	val off: Int,
	val lightSurfaces: Boolean,
	val contrastAdjusted: Boolean
)

internal object AppearanceContrast
{
	const val MIN_TEXT = 4.5
	const val MIN_LARGE = 3.0

	fun channel(argb: Int, shift: Int): Int = (argb ushr shift) and 0xFF

	fun luminance(argb: Int): Double
	{
		fun linear(c: Int): Double
		{
			val s = c / 255.0
			return if(s <= 0.04045) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4)
		}
		val r = linear(channel(argb, 16))
		val g = linear(channel(argb, 8))
		val b = linear(channel(argb, 0))
		return 0.2126 * r + 0.7152 * g + 0.0722 * b
	}

	fun ratio(a: Int, b: Int): Double
	{
		val l1 = luminance(a)
		val l2 = luminance(b)
		val lighter = maxOf(l1, l2)
		val darker = minOf(l1, l2)
		return (lighter + 0.05) / (darker + 0.05)
	}

	fun opaque(argb: Int): Int = argb or 0xFF000000.toInt()

	fun onColor(background: Int): Int
	{
		val bg = opaque(background)
		val white = 0xFFFFFFFF.toInt()
		val black = 0xFF000000.toInt()
		return if(ratio(white, bg) >= ratio(black, bg)) white else black
	}

	fun ensureReadable(foreground: Int, background: Int, minRatio: Double = MIN_TEXT): Int
	{
		val fg = opaque(foreground)
		val bg = opaque(background)
		if(ratio(fg, bg) >= minRatio) return fg
		return onColor(bg)
	}

	fun mix(a: Int, b: Int, amountB: Double): Int
	{
		val t = amountB.coerceIn(0.0, 1.0)
		fun ch(shift: Int) = (channel(a, shift) * (1.0 - t) + channel(b, shift) * t).toInt().coerceIn(0, 255)
		return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
	}

	fun parseHex(raw: String): Int?
	{
		val hex = raw.trim().removePrefix("#")
		if(hex.length != 6 && hex.length != 8) return null
		return hex.toLongOrNull(16)?.toInt()?.let { if(hex.length == 6) it or 0xFF000000.toInt() else it }
	}

	fun toHex(argb: Int): String = String.format("#%06X", argb and 0xFFFFFF)
}

internal object AppearanceResolver
{
	fun resolvedDark(mode: DisplayMode, systemDark: Boolean, preset: ThemePreset): Boolean = when
	{
		preset == ThemePreset.PURE_BLACK && mode != DisplayMode.LIGHT -> true
		mode == DisplayMode.LIGHT -> false
		mode == DisplayMode.DARK || mode == DisplayMode.AMOLED -> true
		else -> systemDark
	}

	fun amoled(mode: DisplayMode, preset: ThemePreset, dark: Boolean): Boolean =
		dark && (mode == DisplayMode.AMOLED || preset == ThemePreset.PURE_BLACK)

	fun resolve(settings: AppearanceSettings, systemDark: Boolean): AppearancePalette
	{
		val dark = resolvedDark(settings.mode, systemDark, settings.preset)
		val amoled = amoled(settings.mode, settings.preset, dark)
		val base = presetPalette(settings.preset, dark, amoled)
		val custom = if(settings.preset == ThemePreset.CUSTOM) settings.custom else emptyMap()
		fun pick(role: ColorRole, fallback: Int) = custom[role]?.let(AppearanceContrast::opaque) ?: fallback

		val background = pick(ColorRole.MAIN_BACKGROUND, base.background)
		val secondary = pick(ColorRole.SECONDARY_BACKGROUND, base.secondaryBackground)
		val accent = pick(ColorRole.PRIMARY_ACCENT, base.primaryAccent)
		val secondaryAccent = pick(ColorRole.SECONDARY_ACCENT, base.secondaryAccent)
		val button = pick(ColorRole.BUTTON, base.button)
		val selected = pick(ColorRole.SELECTED, base.selected)
		val navigation = pick(ColorRole.NAVIGATION, base.navigation)
		val card = pick(ColorRole.CARD, base.card)
		val overlay = pick(ColorRole.OVERLAY, base.overlay)
		val requestedText = pick(ColorRole.TEXT, base.text)

		val text = AppearanceContrast.ensureReadable(requestedText, background)
		val textOnCard = AppearanceContrast.ensureReadable(text, card)
		val textOnNav = AppearanceContrast.ensureReadable(text, navigation)
		val textOnSecondary = AppearanceContrast.ensureReadable(text, secondary)
		val safeText = listOf(text, textOnCard, textOnNav, textOnSecondary)
			.minBy { AppearanceContrast.ratio(it, background) }
			.let { AppearanceContrast.ensureReadable(it, background) }
			.let { AppearanceContrast.ensureReadable(it, card) }
			.let { AppearanceContrast.ensureReadable(it, navigation) }
			.let { AppearanceContrast.ensureReadable(it, secondary) }

		val onButton = AppearanceContrast.ensureReadable(AppearanceContrast.onColor(button), button)
		val onSelected = AppearanceContrast.ensureReadable(AppearanceContrast.onColor(selected), selected)
		val onNavigation = AppearanceContrast.ensureReadable(safeText, navigation)
		val onOverlay = AppearanceContrast.ensureReadable(safeText, overlay)
		val muted = AppearanceContrast.ensureReadable(
			AppearanceContrast.mix(safeText, background, 0.28), background, AppearanceContrast.MIN_LARGE)

		val adjusted = safeText != AppearanceContrast.opaque(requestedText) ||
			onButton != AppearanceContrast.onColor(button) ||
			AppearanceContrast.ratio(requestedText, background) < AppearanceContrast.MIN_TEXT

		return AppearancePalette(
			background = background,
			secondaryBackground = secondary,
			primaryAccent = accent,
			secondaryAccent = secondaryAccent,
			button = button,
			onButton = onButton,
			selected = selected,
			onSelected = onSelected,
			navigation = navigation,
			onNavigation = onNavigation,
			text = safeText,
			textMuted = muted,
			card = card,
			overlay = overlay,
			onOverlay = onOverlay,
			outline = AppearanceContrast.mix(safeText, background, 0.55),
			hairline = if(dark) 0x33FFFFFF else 0x33000000,
			error = if(dark) 0xFFFF8A8A.toInt() else 0xFFB3261E.toInt(),
			ready = 0xFF4ADE80.toInt(),
			standby = 0xFFFFC857.toInt(),
			off = if(dark) 0xFF8A97AB.toInt() else 0xFF5B6472.toInt(),
			lightSurfaces = !dark,
			contrastAdjusted = adjusted
		)
	}

	private data class Base(
		val background: Int, val secondaryBackground: Int, val primaryAccent: Int, val secondaryAccent: Int,
		val button: Int, val selected: Int, val navigation: Int, val text: Int, val card: Int, val overlay: Int
	)

	private fun presetPalette(preset: ThemePreset, dark: Boolean, amoled: Boolean): Base
	{
		val accent = when(preset)
		{
			ThemePreset.BLACK_GOLD -> 0xFFE8C547.toInt()
			ThemePreset.YELLOW_RED -> 0xFFFFD60A.toInt()
			ThemePreset.PURE_BLACK -> 0xFFE8E8E8.toInt()
			else -> 0xFFA78BFA.toInt()
		}
		val secondaryAccent = when(preset)
		{
			ThemePreset.BLACK_GOLD -> 0xFFF5E6A8.toInt()
			ThemePreset.YELLOW_RED -> 0xFFE11D2E.toInt()
			ThemePreset.PURE_BLACK -> 0xFFB0B0B0.toInt()
			else -> 0xFFC4B5FD.toInt()
		}
		return if(!dark)
		{
			Base(
				background = 0xFFF4F1EA.toInt(),
				secondaryBackground = 0xFFE7E1D6.toInt(),
				primaryAccent = if(preset == ThemePreset.YELLOW_RED) 0xFFC2410C.toInt() else accent,
				secondaryAccent = secondaryAccent,
				button = if(preset == ThemePreset.YELLOW_RED) 0xFFC2410C.toInt() else accent,
				selected = if(preset == ThemePreset.YELLOW_RED) 0xFFC2410C.toInt() else accent,
				navigation = 0xFFEDE7DC.toInt(),
				text = 0xFF1A1A1A.toInt(),
				card = 0xFFFFFBF5.toInt(),
				overlay = 0xF2FFFFFF.toInt()
			)
		}
		else
		{
			val bg = if(amoled) 0xFF000000.toInt() else 0xFF090A14.toInt()
			val secondary = if(amoled) 0xFF0A0A0A.toInt() else 0xFF101222.toInt()
			val card = if(amoled) 0xFF121212.toInt() else 0xFF16182A.toInt()
			val nav = if(amoled) 0xFF000000.toInt() else 0xFF090A14.toInt()
			val overlay = if(amoled) 0xE6000000.toInt() else 0xE616182A.toInt()
			val button = when(preset)
			{
				ThemePreset.YELLOW_RED -> 0xFFE11D2E.toInt()
				else -> accent
			}
			Base(
				background = bg,
				secondaryBackground = secondary,
				primaryAccent = accent,
				secondaryAccent = secondaryAccent,
				button = button,
				selected = accent,
				navigation = nav,
				text = 0xFFF4F4F5.toInt(),
				card = card,
				overlay = overlay
			)
		}
	}

	fun defaultCustomFrom(settings: AppearanceSettings, systemDark: Boolean): Map<ColorRole, Int>
	{
		val palette = resolve(settings.copy(preset = if(settings.preset == ThemePreset.CUSTOM) ThemePreset.BLACK_PURPLE else settings.preset, custom = emptyMap()), systemDark)
		return mapOf(
			ColorRole.MAIN_BACKGROUND to palette.background,
			ColorRole.SECONDARY_BACKGROUND to palette.secondaryBackground,
			ColorRole.PRIMARY_ACCENT to palette.primaryAccent,
			ColorRole.SECONDARY_ACCENT to palette.secondaryAccent,
			ColorRole.BUTTON to palette.button,
			ColorRole.SELECTED to palette.selected,
			ColorRole.NAVIGATION to palette.navigation,
			ColorRole.TEXT to palette.text,
			ColorRole.CARD to palette.card,
			ColorRole.OVERLAY to palette.overlay
		)
	}
}
