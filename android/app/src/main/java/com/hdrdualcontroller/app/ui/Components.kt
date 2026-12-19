// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import com.hdrdualcontroller.app.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppScaffold(
	title: String,
	onBack: (() -> Unit)? = null,
	actions: @Composable RowScope.() -> Unit = {},
	floatingActionButton: @Composable () -> Unit = {},
	showTopBar: Boolean = true,
	content: @Composable (PaddingValues) -> Unit
)
{
	val backFocus = remember { FocusRequester() }
	val tv = rememberTelevision()
	LaunchedEffect(tv, onBack) {
		if(tv && onBack != null && TvFocusRestore.consume())
		{
			kotlinx.coroutines.delay(50)
			runCatching { backFocus.requestFocus() }
		}
	}
	Scaffold(
		topBar = {
			if(showTopBar) TopAppBar(
				title = { Text(title) },
				navigationIcon = {
					if(onBack != null)
						IconButton(onClick = onBack, modifier = Modifier.focusRequester(backFocus).dpadTarget(androidx.compose.foundation.shape.CircleShape)) {
							Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
						}
				},
				actions = actions
			)
		},
		floatingActionButton = floatingActionButton,
		content = content
	)
}

@Composable
fun DrawableIcon(@DrawableRes id: Int, contentDescription: String?)
{
	Icon(painterResource(id), contentDescription = contentDescription)
}
