// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui

import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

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

/** Visible D-pad highlight on television. Phones keep the existing touch appearance. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.dpadTarget(shape: Shape = RoundedCornerShape(16.dp)): Modifier {
	if(!rememberTelevision()) return this
	val bring = remember { BringIntoViewRequester() }
	var focused by remember { mutableStateOf(false) }
	val border by animateDpAsState(if(focused) 3.dp else 0.dp, tween(140), label = "dpadBorder")
	val scale by animateFloatAsState(if(focused) 1.04f else 1f, tween(140), label = "dpadScale")
	val color = MaterialTheme.colorScheme.primary
	LaunchedEffect(focused) { if(focused) runCatching { bring.bringIntoView() } }
	return this
		.bringIntoViewRequester(bring)
		.onFocusChanged { focused = it.isFocused || it.hasFocus }
		.graphicsLayer {
			scaleX = scale
			scaleY = scale
		}
		.border(border, if(focused) color else Color.Transparent, shape)
		.clip(shape)
}
