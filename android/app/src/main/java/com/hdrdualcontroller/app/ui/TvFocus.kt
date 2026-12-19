// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui

import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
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

/** Bright cyan ring that stays visible on dark TV surfaces and purple filled buttons. */
internal val TvFocusRing = Color(0xFF5CFFFF)
internal val TvFocusFill = Color(0x665CFFFF)

/**
 * Visible D-pad highlight on television. Phones keep the existing touch appearance.
 * [includeChildren] lights the whole card when any inner control is focused.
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
	val border by animateDpAsState(if(focused) 3.dp else 0.dp, tween(120), label = "dpadBorder")
	val scale by animateFloatAsState(if(focused) 1.05f else 1f, tween(120), label = "dpadScale")
	val elevation by animateDpAsState(if(focused) 10.dp else 0.dp, tween(120), label = "dpadElevation")
	LaunchedEffect(focused) { if(focused) runCatching { bring.bringIntoView() } }
	return this
		.bringIntoViewRequester(bring)
		.onFocusChanged { focused = it.isFocused || (includeChildren && it.hasFocus) }
		.zIndex(if(focused) 1f else 0f)
		.graphicsLayer {
			scaleX = scale
			scaleY = scale
			shadowElevation = elevation.toPx()
			this.shape = shape
			clip = false
		}
		.background(if(focused) TvFocusFill else Color.Transparent, shape)
		.border(border, if(focused) TvFocusRing else Color.Transparent, shape)
}
