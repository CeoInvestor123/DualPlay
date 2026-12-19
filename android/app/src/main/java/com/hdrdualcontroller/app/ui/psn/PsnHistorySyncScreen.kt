// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.psn

import android.content.pm.PackageManager
import android.content.res.Configuration
import android.webkit.CookieManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hdrdualcontroller.app.psn.PsnDiag
import com.hdrdualcontroller.app.psn.PsnHistoryAuth
import com.hdrdualcontroller.app.psn.PsnHistoryStore
import com.hdrdualcontroller.app.psn.PsnHttpException
import com.hdrdualcontroller.app.ui.AppScaffold
import com.hdrdualcontroller.app.ui.dpadTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface HistorySyncState {
	data object TryingSilent: HistorySyncState
	data object WebLogin: HistorySyncState
	data object Saving: HistorySyncState
	data class Failed(val message: String): HistorySyncState
}

/** Optional isolated PS App sign-in used only to sync Recently Played. Remote Play tokens stay untouched. */
@Composable
fun PsnHistorySyncScreen(onBack: () -> Unit, onSynced: () -> Unit)
{
	val context = LocalContext.current
	val isTv = remember(context) {
		context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
			(context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
	}
	val scope = rememberCoroutineScope()
	var state by remember { mutableStateOf<HistorySyncState>(HistorySyncState.TryingSilent) }
	var attempt by remember { mutableStateOf(0) }

	fun finishWithCode(code: String) {
		if(state != HistorySyncState.WebLogin) return
		state = HistorySyncState.Saving
		scope.launch {
			val result = withContext(Dispatchers.IO) {
				PsnDiag.init(context)
				runCatching { PsnHistoryAuth.exchangeCode(code) }
			}
			result.onSuccess {
				PsnHistoryStore(context).save(it)
				onSynced()
			}.onFailure {
				val message = if(it is PsnHttpException) "HTTP " + it.httpCode else it.javaClass.simpleName
				state = HistorySyncState.Failed(message)
			}
		}
	}

	androidx.compose.runtime.LaunchedEffect(Unit) {
		val silent = withContext(Dispatchers.IO) {
			PsnDiag.init(context)
			runCatching { PsnHistoryAuth.trySilentFromWebView(context) }.getOrDefault(false)
		}
		state = if(silent) {
			onSynced()
			HistorySyncState.Saving
		} else HistorySyncState.WebLogin
	}

	AppScaffold(title = "Sync PSN game history", onBack = onBack) { padding ->
		Box(Modifier.padding(padding).fillMaxSize()) {
			when(val current = state) {
				HistorySyncState.TryingSilent, HistorySyncState.Saving ->
					Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
						CircularProgressIndicator()
						Text("Syncing PSN game history…", Modifier.padding(top = 16.dp))
					}
				HistorySyncState.WebLogin ->
					Column(Modifier.fillMaxSize()) {
						Text(
							"This signs in to PlayStation game history only. Remote Play stays signed in.",
							style = MaterialTheme.typography.bodySmall,
							modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
						androidx.compose.runtime.key(attempt) {
							PsnWebView(
								isTv = isTv,
								startUrl = PsnHistoryAuth.loginUrl(),
								acceptRedirect = { url -> PsnHistoryAuth.isRedirect(url) },
								onRedirect = { url ->
									val code = PsnHistoryAuth.extractCode(url)
									if(code != null) finishWithCode(code)
									else state = HistorySyncState.Failed("History sign-in did not return a code")
								},
								onFailure = { reason -> state = HistorySyncState.Failed(reason) },
								modifier = Modifier.weight(1f).fillMaxWidth(),
								allowCustomScheme = true)
						}
						OutlinedButton(
							onClick = onBack,
							modifier = Modifier.fillMaxWidth().padding(8.dp).dpadTarget()
						) { Text("Cancel") }
					}
				is HistorySyncState.Failed ->
					Column(
						Modifier.align(Alignment.Center).padding(24.dp),
						horizontalAlignment = Alignment.CenterHorizontally,
						verticalArrangement = Arrangement.spacedBy(16.dp)
					) {
						Text("Could not sync PSN game history (${current.message}). Remote Play is unchanged.",
							color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
						Button(onClick = {
							CookieManager.getInstance().removeAllCookies(null)
							attempt++
							state = HistorySyncState.WebLogin
						}, modifier = Modifier.dpadTarget()) { Text("Try again") }
						OutlinedButton(onClick = onBack, modifier = Modifier.dpadTarget()) { Text("Back") }
					}
			}
		}
	}
}
