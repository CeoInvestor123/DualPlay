// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

fun Int.toComposeColor(): Color = Color(this)

// First Sin OLED palette. Retain existing identifiers for source compatibility.
object DualPlayColors
{
	val Blue = Color(0xFFA78BFA)
	val BlueContainer = Color(0xFF4C1D95)
	val Background = Color(0xFF090A14)
	val SurfaceLow = Color(0xFF101222)
	val Surface = Color(0xFF16182A)
	val SurfaceHigh = Color(0xFF1E2136)
	val SurfaceHighest = Color(0xFF272B42)
	val Outline = Color(0xFF858595)
	val OutlineVariant = Color(0xFF2C3148)
	val Hairline = Color(0x33FFFFFF)
	val Remote = Color(0xFF4FE3E9)
	val OnSurface = Color(0xFFF4F4F5)
	val OnSurfaceVariant = Color(0xFFC4C4D0)
	val Error = Color(0xFFFF8A8A)
	val Ready = Color(0xFF4ADE80)
	val Standby = Color(0xFFFFC857)
	val Off = Color(0xFF8A97AB)
}

private val DualPlayTypography = Typography().let { base ->
	base.copy(
		headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
		headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
		titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
		titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
		titleSmall = base.titleSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
		labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
		bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp),
	)
}

/** Colores de estado de la consola (lista / en reposo / apagada o sin respuesta). */
@Immutable
data class StatusColors(val ready: Color, val standby: Color, val off: Color)

val LocalStatusColors = staticCompositionLocalOf { StatusColors(DualPlayColors.Ready, DualPlayColors.Standby, DualPlayColors.Off) }

val LocalAppearancePalette = staticCompositionLocalOf {
	AppearanceResolver.resolve(AppearanceSettings.DEFAULT, systemDark = true)
}

fun AppearancePalette.toColorScheme() = if(lightSurfaces)
	lightColorScheme(
		primary = primaryAccent.toComposeColor(),
		onPrimary = onButton.toComposeColor(),
		primaryContainer = selected.toComposeColor(),
		onPrimaryContainer = onSelected.toComposeColor(),
		secondary = secondaryAccent.toComposeColor(),
		onSecondary = AppearanceContrast.onColor(secondaryAccent).toComposeColor(),
		secondaryContainer = card.toComposeColor(),
		onSecondaryContainer = text.toComposeColor(),
		tertiary = secondaryAccent.toComposeColor(),
		onTertiary = AppearanceContrast.onColor(secondaryAccent).toComposeColor(),
		background = background.toComposeColor(),
		onBackground = text.toComposeColor(),
		surface = background.toComposeColor(),
		onSurface = text.toComposeColor(),
		surfaceVariant = card.toComposeColor(),
		onSurfaceVariant = textMuted.toComposeColor(),
		surfaceContainerLowest = background.toComposeColor(),
		surfaceContainerLow = secondaryBackground.toComposeColor(),
		surfaceContainer = card.toComposeColor(),
		surfaceContainerHigh = secondaryBackground.toComposeColor(),
		surfaceContainerHighest = card.toComposeColor(),
		outline = outline.toComposeColor(),
		outlineVariant = hairline.toComposeColor(),
		error = error.toComposeColor(),
		onError = Color.White,
	)
else
	darkColorScheme(
		primary = primaryAccent.toComposeColor(),
		onPrimary = onButton.toComposeColor(),
		primaryContainer = selected.toComposeColor(),
		onPrimaryContainer = onSelected.toComposeColor(),
		secondary = secondaryAccent.toComposeColor(),
		onSecondary = AppearanceContrast.onColor(secondaryAccent).toComposeColor(),
		secondaryContainer = card.toComposeColor(),
		onSecondaryContainer = text.toComposeColor(),
		tertiary = secondaryAccent.toComposeColor(),
		onTertiary = AppearanceContrast.onColor(secondaryAccent).toComposeColor(),
		background = background.toComposeColor(),
		onBackground = text.toComposeColor(),
		surface = background.toComposeColor(),
		onSurface = text.toComposeColor(),
		surfaceVariant = card.toComposeColor(),
		onSurfaceVariant = textMuted.toComposeColor(),
		surfaceContainerLowest = background.toComposeColor(),
		surfaceContainerLow = secondaryBackground.toComposeColor(),
		surfaceContainer = card.toComposeColor(),
		surfaceContainerHigh = secondaryBackground.toComposeColor(),
		surfaceContainerHighest = card.toComposeColor(),
		outline = outline.toComposeColor(),
		outlineVariant = hairline.toComposeColor(),
		error = error.toComposeColor(),
		onError = Color(0xFF3D0000),
	)

@Composable
fun DualPlayTheme(
	preview: AppearanceSettings? = null,
	content: @Composable () -> Unit
)
{
	val context = LocalContext.current
	val store = AppearanceStore.get(context)
	val stored by store.state.collectAsState()
	val settings = preview ?: stored
	val systemDark = isSystemInDarkTheme()
	val palette = AppearanceResolver.resolve(settings, systemDark)
	CompositionLocalProvider(
		LocalAppearancePalette provides palette,
		LocalStatusColors provides StatusColors(
			palette.ready.toComposeColor(), palette.standby.toComposeColor(), palette.off.toComposeColor())
	) {
		MaterialTheme(
			colorScheme = palette.toColorScheme(),
			typography = DualPlayTypography,
			content = content
		)
	}
}
