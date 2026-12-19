// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.psn

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import android.os.Handler
import android.os.Looper
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.psn.PsnLoginPaste
import com.hdrdualcontroller.app.psn.PsnPhonePasteServer
import com.hdrdualcontroller.app.psn.QrCodeBitmap
import com.hdrdualcontroller.app.ui.dpadTarget

internal object QrSignInLayout {
	fun landscape(widthDp: Int) = widthDp >= 700
	fun topSafePadding(television: Boolean, heightDp: Int): Dp =
		when {
			television && heightDp <= 720 -> 36.dp
			television -> 48.dp
			else -> 16.dp
		}
	fun qrSize(maxWidthDp: Int, maxHeightDp: Int, landscape: Boolean): Dp {
		val budget = if(landscape) minOf(maxWidthDp / 2 - 48, maxHeightDp - 220) else minOf(maxWidthDp - 64, 280)
		return budget.coerceIn(148, 260).dp
	}
}

@Composable
internal fun PsnPhoneQrPanel(
	loginUrl: String,
	pasted: String,
	pasteError: Boolean,
	primaryFocus: FocusRequester,
	onPasteChange: (String) -> Unit,
	onComplete: (String) -> Unit,
	onCancel: () -> Unit
) {
	val configuration = LocalConfiguration.current
	val landscape = QrSignInLayout.landscape(configuration.screenWidthDp)
	val television = configuration.uiMode and android.content.res.Configuration.UI_MODE_TYPE_MASK ==
		android.content.res.Configuration.UI_MODE_TYPE_TELEVISION
	var helperUrl by remember { mutableStateOf<String?>(null) }
	val completeNow by rememberUpdatedState(onComplete)
	val mainHandler = remember { Handler(Looper.getMainLooper()) }

	DisposableEffect(loginUrl) {
		val lanIp = PsnPhonePasteServer.lanIpv4()
		val server = if(lanIp == null) null else PsnPhonePasteServer(lanIp) { received ->
			mainHandler.post { completeNow(received) }
		}
		if(server != null) {
			runCatching { server.start() }
			helperUrl = server.url.takeIf { server.port > 0 }
		} else helperUrl = null
		onDispose {
			server?.stop()
			helperUrl = null
		}
	}

	val loginQr = remember(loginUrl) { QrCodeBitmap.encode(loginUrl) }
	val helperQr = remember(helperUrl) { helperUrl?.let { QrCodeBitmap.encode(it) } }

	BoxWithConstraints(Modifier.fillMaxSize()) {
		val qrSize = QrSignInLayout.qrSize(maxWidth.value.toInt(), maxHeight.value.toInt(), landscape)
		val topPad = QrSignInLayout.topSafePadding(television || landscape, maxHeight.value.toInt())
		Column(
			Modifier.fillMaxSize().verticalScroll(rememberScrollState())
				.padding(start = 24.dp, end = 24.dp, top = topPad, bottom = 28.dp),
			verticalArrangement = Arrangement.spacedBy(12.dp)
		) {
			Text(stringResource(R.string.psn_login_phone_title), style = MaterialTheme.typography.titleLarge)
			Text(stringResource(R.string.psn_login_phone_help))
			Text(stringResource(R.string.psn_login_redirect_private), style = MaterialTheme.typography.bodySmall)

			val qrImage: @Composable (android.graphics.Bitmap, String) -> Unit = { bitmap, label ->
				Image(
					bitmap.asImageBitmap(), label,
					Modifier.size(qrSize)
						.background(Color.White, RoundedCornerShape(12.dp))
						.padding(12.dp),
					contentScale = ContentScale.Fit)
			}

			val step1: @Composable () -> Unit = {
				Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(stringResource(R.string.psn_login_phone_step1), style = MaterialTheme.typography.titleMedium)
					if(loginQr != null) qrImage(loginQr, stringResource(R.string.psn_login_phone_step1))
					Text(stringResource(R.string.psn_login_phone_step1_hint), style = MaterialTheme.typography.bodySmall)
				}
			}
			val step2: @Composable () -> Unit = {
				Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
					if(helperUrl != null && helperQr != null) {
						Text(stringResource(R.string.psn_login_phone_step2), style = MaterialTheme.typography.titleMedium)
						qrImage(helperQr, stringResource(R.string.psn_login_phone_step2))
						Text(helperUrl!!, style = MaterialTheme.typography.bodySmall)
						Text(stringResource(R.string.psn_login_phone_step2_hint), style = MaterialTheme.typography.bodySmall)
					} else {
						Text(stringResource(R.string.psn_login_phone_no_lan), style = MaterialTheme.typography.bodySmall)
					}
					OutlinedTextField(
						value = pasted,
						onValueChange = onPasteChange,
						label = { Text(stringResource(R.string.psn_login_phone_paste_hint)) },
						singleLine = true,
						keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
						visualTransformation = PasswordVisualTransformation(),
						isError = pasteError,
						supportingText = { if(pasteError) Text(PsnLoginPaste.invalidMessage()) },
						modifier = Modifier.fillMaxWidth().dpadTarget())
					Button(
						onClick = { onComplete(pasted) },
						modifier = Modifier.fillMaxWidth().focusRequester(primaryFocus).dpadTarget()
					) { Text(stringResource(R.string.psn_login_phone_complete)) }
					OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().dpadTarget()) {
						Text(stringResource(R.string.psn_login_retry))
					}
				}
			}

			if(landscape) {
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
					Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) { step1() }
					Column(Modifier.weight(1f)) { step2() }
				}
			} else {
				step1()
				step2()
			}
		}
	}
}
