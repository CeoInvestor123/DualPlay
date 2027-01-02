// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui

import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/** Set when PSN sign-in succeeds so the screen underneath can take D-pad focus again. */
internal object TvFocusRestore {
	@Volatile private var pending = false
	fun mark() { pending = true }
	fun consume(): Boolean {
		if(!pending) return false
		pending = false
		return true
	}
}

@Composable
internal fun rememberTelevision(): Boolean {
	val context = LocalContext.current
	val configuration = LocalConfiguration.current
	return remember(configuration.uiMode) {
		context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
			(configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
	}
}

/** Bright ring that stays visible on dark TV surfaces; tint follows the active appearance accent. */
internal val TvFocusRing = Color(0xFF5CFFFF)
internal val TvFocusFill = Color(0x665CFFFF)

@Composable
internal fun tvFocusRing(): Color {
	val accent = androidx.compose.material3.MaterialTheme.colorScheme.primary
	return Color(
		red = (accent.red * 0.25f + 0.75f).coerceAtMost(1f),
		green = (accent.green * 0.25f + 0.75f).coerceAtMost(1f),
		blue = (accent.blue * 0.25f + 0.75f).coerceAtMost(1f),
		alpha = 1f
	)
}

/**
 * Visible D-pad highlight on television. Phones keep the existing touch appearance.
 * [includeChildren] lights the whole card when any inner control is focused.
 * Beta 49 preview: thick bright ring plus a slight scale-up so rail and cards stay obvious at 10 feet.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.dpadTarget(
	shape: Shape = RoundedCornerShape(16.dp),
	includeChildren: Boolean = false
): Modifier {
	if(!rememberTelevision()) return this
	val bring = remember { BringIntoViewRequester() }
	var focused by remember { mutableStateOf(false) }
	LaunchedEffect(focused) { if(focused) runCatching { bring.bringIntoView() } }
	val ring = TvFocusRing
	val glow = Color(0x665CFFFF)
	val fill = Color(0x265CFFFF)
	return this
		.bringIntoViewRequester(bring)
		.onFocusChanged { focused = it.isFocused || (includeChildren && it.hasFocus) }
		.zIndex(if(focused) 1f else 0f)
		.background(if(focused) fill else Color.Transparent, shape)
		.border(if(focused) 5.dp else 0.dp, if(focused) glow else Color.Transparent, shape)
		.border(if(focused) 2.dp else 0.dp, if(focused) ring else Color.Transparent, shape)
}

/** Horizontal groups keep directional focus within the row; Up/Down can leave it. */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.horizontalRowFocus(): Modifier =
    if(!rememberTelevision()) this else this.focusProperties {
        exit = { direction ->
            if(direction == FocusDirection.Left || direction == FocusDirection.Right) FocusRequester.Cancel else FocusRequester.Default
        }
    }.focusGroup()
