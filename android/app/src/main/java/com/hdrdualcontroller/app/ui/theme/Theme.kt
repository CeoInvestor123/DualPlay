// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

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

private val DarkColors = darkColorScheme(
	primary = DualPlayColors.Blue,
	onPrimary = Color(0xFF190B36),
	primaryContainer = DualPlayColors.BlueContainer,
	onPrimaryContainer = Color(0xFFEDE9FE),
	secondary = Color(0xFFC4B5FD),
	onSecondary = Color(0xFF20113D),
	secondaryContainer = DualPlayColors.SurfaceHighest,
	onSecondaryContainer = DualPlayColors.OnSurface,
	tertiary = Color(0xFFDDD6FE),
	onTertiary = Color(0xFF241444),
	background = DualPlayColors.Background,
	onBackground = DualPlayColors.OnSurface,
	surface = DualPlayColors.Background,
	onSurface = DualPlayColors.OnSurface,
	surfaceVariant = DualPlayColors.SurfaceHighest,
	onSurfaceVariant = DualPlayColors.OnSurfaceVariant,
	surfaceContainerLowest = Color(0xFF050507),
	surfaceContainerLow = DualPlayColors.SurfaceLow,
	surfaceContainer = DualPlayColors.Surface,
	surfaceContainerHigh = DualPlayColors.SurfaceHigh,
	surfaceContainerHighest = DualPlayColors.SurfaceHighest,
	outline = DualPlayColors.Outline,
	outlineVariant = DualPlayColors.OutlineVariant,
	error = DualPlayColors.Error,
	onError = Color(0xFF3D0000),
)

/** Jerarquía tipográfica: fuente del sistema (sin descargas ni licencias extra), con pesos y tamaños ajustados. */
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

@Composable
fun DualPlayTheme(content: @Composable () -> Unit)
{
	// Siempre oscuro: los drawables vectoriales heredados resuelven ?attr/colorOnSurface contra el tema XML oscuro.
	MaterialTheme(
		colorScheme = DarkColors,
		typography = DualPlayTypography,
		content = content
	)
}
