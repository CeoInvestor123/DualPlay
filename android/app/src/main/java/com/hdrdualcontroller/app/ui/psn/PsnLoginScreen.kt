// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.psn

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.http.SslError
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceResponse
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import com.hdrdualcontroller.app.ui.dpadTarget
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.hdrdualcontroller.app.R
import com.hdrdualcontroller.app.psn.PsnAccountStore
import com.hdrdualcontroller.app.psn.PsnAuth
import com.hdrdualcontroller.app.psn.PsnDiag
import com.hdrdualcontroller.app.psn.PsnHttpException
import com.hdrdualcontroller.app.psn.PsnLoginPaste
import com.hdrdualcontroller.app.psn.PsnLoginRedirectPolicy
import com.hdrdualcontroller.app.ui.AppScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface LoginState
{
	data object WebLogin: LoginState
	data object GettingAccount: LoginState
    data object ResettingWebLogin: LoginState
    data class WebFailed(val message: String): LoginState
	data class Failed(val message: String): LoginState
	/** Plan B: abrir el navegador y pegar la URL de redirect (si Sony rechaza el WebView). */
	data object PasteUrl: LoginState
	/** Phone / QR paste login for Android TV when the embedded WebView is blocked. */
	data object PhoneQr: LoginState
}

@Composable
fun PsnLoginScreen(onBack: () -> Unit, onLoggedIn: () -> Unit)
{
	val context = LocalContext.current
    val isTv = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) ||
            (context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION
    }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { PsnDiag.init(context) }
    }
	val scope = rememberCoroutineScope()
	val store = remember { PsnAccountStore(context) }
	var state by remember { mutableStateOf<LoginState>(LoginState.WebLogin) }
	var attempt by remember { mutableStateOf(0) }
	var pasted by remember { mutableStateOf("") }
	var pasteError by remember { mutableStateOf(false) }
	var phoneLoginUrl by remember { mutableStateOf("") }
    var browserError by remember { mutableStateOf(false) }
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(state, isTv) {
        if(!isTv || state is LoginState.WebLogin || state is LoginState.GettingAccount || state is LoginState.ResettingWebLogin)
            return@LaunchedEffect
        kotlinx.coroutines.delay(50)
        runCatching { primaryFocus.requestFocus() }
    }

    // The user explicitly requests a new session; wait for cookie removal before
    // creating a new WebView. This never changes browser cookies or app account data.
    fun retryWebLogin() {
        if (state == LoginState.ResettingWebLogin || state == LoginState.GettingAccount) return
        pasted = ""
        pasteError = false
        browserError = false
        attempt++
        state = LoginState.ResettingWebLogin
        try {
            CookieManager.getInstance().removeAllCookies {
                if (state == LoginState.ResettingWebLogin) state = LoginState.WebLogin
            }
        } catch (_: Exception) {
            state = LoginState.WebLogin
        }
    }

    fun openBrowserChoice() {
        browserError = false
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(PsnAuth.loginUrl)).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            context.startActivity(Intent.createChooser(intent, context.getString(R.string.psn_login_open_browser)))
        } catch (_: android.content.ActivityNotFoundException) {
            browserError = true
        } catch (_: SecurityException) {
            browserError = true
        }
    }

    fun openPhoneQr() {
        pasted = ""
        pasteError = false
        browserError = false
        phoneLoginUrl = PsnAuth.loginUrl
        state = LoginState.PhoneQr
    }

	fun exchange(code: String)
	{
		if (state != LoginState.WebLogin && state != LoginState.PasteUrl && state != LoginState.PhoneQr) return
        state = LoginState.GettingAccount
        pasted = ""
        pasteError = false
		scope.launch {
			val result = withContext(Dispatchers.IO) { PsnDiag.init(context); PsnAuth.fetchAccount(code, store.accountId) }
			// La cookie de sesión de Sony no debe quedar en el WebView.
			CookieManager.getInstance().removeAllCookies(null)
			result.onSuccess {
				store.save(it)
				onLoggedIn()
			}.onFailure {
				val message = if (it is PsnHttpException) "HTTP " + it.httpCode
                    else it.javaClass.simpleName
                state = LoginState.Failed(message)
			}
		}
	}

    fun completePaste(raw: String) {
        val code = PsnLoginPaste.codeFrom(raw)
        if(code == null) pasteError = true else exchange(code)
    }

	AppScaffold(title = stringResource(R.string.psn_login_title), onBack = onBack) { padding ->
		Box(Modifier.padding(padding).fillMaxSize())
		{
			when(val current = state)
			{
                LoginState.WebLogin ->
                {
                    Column(Modifier.fillMaxSize()) {
                        // TV controls remain reachable without scrolling the Sony web page.
                        if (isTv) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.psn_login_embedded), style = MaterialTheme.typography.titleMedium)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(onClick = { retryWebLogin() }, modifier = Modifier.dpadTarget()) {
                                    Text(stringResource(R.string.psn_login_retry))
                                }
                                OutlinedButton(onClick = { state = LoginState.PasteUrl }, modifier = Modifier.focusRequester(primaryFocus).dpadTarget()) {
                                    Text(stringResource(R.string.psn_login_use_browser))
                                }
                                OutlinedButton(onClick = { openPhoneQr() }, modifier = Modifier.dpadTarget()) {
                                    Text(stringResource(R.string.psn_login_phone_qr))
                                }
                            }
                        }
                        // Compose key changes the instance; it does not just update a stale WebView.
                        key(attempt) {
                            val generation = attempt
                            PsnWebView(
                                isTv = isTv,
                                onRedirect = { url ->
                                    if (state == LoginState.WebLogin && attempt == generation) {
                                        val code = PsnAuth.extractCode(url)
                                        if (code != null) exchange(code)
                                        else state = LoginState.WebFailed(context.getString(R.string.psn_login_paste_invalid))
                                    }
                                },
                                onFailure = { reason ->
                                    if (state == LoginState.WebLogin && attempt == generation) state = LoginState.WebFailed(reason)
                                },
                                modifier = Modifier.weight(1f).fillMaxWidth())
                        }
                        if (!isTv) Row(Modifier.fillMaxWidth().padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { retryWebLogin() }, modifier = Modifier.weight(1f).dpadTarget()) {
                                Text(stringResource(R.string.psn_login_retry))
                            }
                            OutlinedButton(onClick = { state = LoginState.PasteUrl }, modifier = Modifier.weight(1f).dpadTarget()) {
                                Text(stringResource(R.string.psn_login_use_browser))
                            }
                            OutlinedButton(onClick = { openPhoneQr() }, modifier = Modifier.weight(1f).dpadTarget()) {
                                Text(stringResource(R.string.psn_login_phone_qr))
                            }
                        }
                    }
                }

                LoginState.ResettingWebLogin ->
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.psn_login_resetting), Modifier.padding(top = 16.dp))
                    }

                is LoginState.WebFailed ->
                    Column(Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(stringResource(R.string.psn_login_web_error, current.message),
                            color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
                        Text(stringResource(R.string.psn_login_web_help), textAlign = TextAlign.Center)
                        Button(onClick = { retryWebLogin() }, modifier = Modifier.focusRequester(primaryFocus).dpadTarget()) { Text(stringResource(R.string.psn_login_retry)) }
                        OutlinedButton(onClick = { state = LoginState.PasteUrl }, modifier = Modifier.dpadTarget()) {
                            Text(stringResource(R.string.psn_login_use_browser))
                        }
                        OutlinedButton(onClick = { openPhoneQr() }, modifier = Modifier.dpadTarget()) {
                            Text(stringResource(R.string.psn_login_phone_qr))
                        }
                    }

				LoginState.GettingAccount ->
					Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally)
					{
						CircularProgressIndicator()
						Text(stringResource(R.string.psn_login_getting_account), Modifier.padding(top = 16.dp))
					}

				is LoginState.Failed ->
					Column(
						Modifier.align(Alignment.Center).padding(24.dp),
						horizontalAlignment = Alignment.CenterHorizontally,
						verticalArrangement = Arrangement.spacedBy(16.dp)
					) {
						Text(
							stringResource(R.string.psn_login_error, current.message),
							color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
						Button(onClick = { retryWebLogin() }, modifier = Modifier.focusRequester(primaryFocus).dpadTarget()) { Text(stringResource(R.string.psn_login_retry)) }
						OutlinedButton(onClick = { state = LoginState.PasteUrl }, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.psn_login_use_browser)) }
						OutlinedButton(onClick = { openPhoneQr() }, modifier = Modifier.dpadTarget()) { Text(stringResource(R.string.psn_login_phone_qr)) }
					}

				LoginState.PasteUrl ->
					Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp))
					{
						Text(stringResource(R.string.psn_login_paste_info))
                        Text(stringResource(R.string.psn_login_redirect_private), style = MaterialTheme.typography.bodySmall)
						OutlinedButton(
							onClick = { openBrowserChoice() },
							modifier = Modifier.fillMaxWidth().focusRequester(primaryFocus).dpadTarget()
						) { Text(stringResource(R.string.psn_login_open_browser)) }
                        if (browserError) Text(stringResource(R.string.psn_login_browser_unavailable), color = MaterialTheme.colorScheme.error)
						OutlinedTextField(
							value = pasted,
							onValueChange = { pasted = it; pasteError = false },
							label = { Text(stringResource(R.string.psn_login_paste_hint)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            visualTransformation = PasswordVisualTransformation(),
							isError = pasteError,
							supportingText = { if(pasteError) Text(stringResource(R.string.psn_login_paste_invalid)) },
							modifier = Modifier.fillMaxWidth())
						Button(
							onClick = { completePaste(pasted) },
							modifier = Modifier.fillMaxWidth().dpadTarget()
						) { Text(stringResource(R.string.psn_login_paste_submit)) }
						OutlinedButton(
							onClick = { retryWebLogin() },
							modifier = Modifier.fillMaxWidth().dpadTarget()
						) { Text(stringResource(R.string.psn_login_retry)) }
					}

				LoginState.PhoneQr ->
					PsnPhoneQrPanel(
						loginUrl = phoneLoginUrl,
						pasted = pasted,
						pasteError = pasteError,
						primaryFocus = primaryFocus,
						onPasteChange = { pasted = it; pasteError = false },
						onComplete = { completePaste(it) },
						onCancel = { retryWebLogin() })
			}
		}
	}
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PsnWebView(
    isTv: Boolean, onRedirect: (String) -> Unit,
    onFailure: (String) -> Unit, modifier: Modifier
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                // The working phone path retains its established settings. For Android
                // TV, use the genuine platform WebView identity rather than spoofing a browser.
                if (!isTv) {
                    settings.userAgentString = settings.userAgentString.replace("; wv", "")
                } else {
                    settings.useWideViewPort = true
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.safeBrowsingEnabled = true
                    // Dedicated, short-lived PSN WebView only: allow identity-provider
                    // cookies for standard cross-origin sign-in; do not alter other browsers.
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    isFocusable = true
                    isFocusableInTouchMode = true
                    post { runCatching { requestFocus() } }
                }
                val pkg = runCatching { WebView.getCurrentWebViewPackage() }.getOrNull()
                PsnDiag.log("PSN embedded sign-in: platform=" + (if (isTv) "Android TV" else "Android") +
                    ", WebView=" + (pkg?.packageName ?: "unavailable") + " " + (pkg?.versionName ?: "unknown"))
                var finished = false
                val seenSubresourceStatuses = mutableSetOf<Int>()
                fun fail(reason: String) {
                    if (finished) return
                    finished = true
                    onFailure(reason)
                }
                fun complete(url: String) {
                    if (finished) return
                    finished = true
                    onRedirect(url)
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url.toString()
                        if (PsnLoginRedirectPolicy.accepts(url, PsnAuth.REDIRECT_PAGE)) {
                            if (request.isForMainFrame) complete(url)
                            return true
                        }
                        // Never open non-HTTPS top-level navigation inside the TV login.
                        if (isTv && request.isForMainFrame && request.url.scheme != "https") {
                            PsnDiag.log("PSN embedded sign-in: non-HTTPS main-frame navigation not opened")
                            return true
                        }
                        return false
                    }
                    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                        if (url != null && PsnLoginRedirectPolicy.accepts(url, PsnAuth.REDIRECT_PAGE) && !finished) {
                            finished = true
                            view.stopLoading()
                            onRedirect(url)
                        }
                    }
                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                        if (!request.isForMainFrame || finished) return
                        // Never log URLs, response text, credentials, cookies or redirect codes.
                        PsnDiag.log("PSN embedded sign-in: main-frame network error " + error.errorCode)
                        fail(context.getString(R.string.psn_login_web_network, error.errorCode))
                    }
                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                        if (finished) return
                        val code = response.statusCode
                        if (request.isForMainFrame) {
                            PsnDiag.log("PSN embedded sign-in: main-frame HTTP " + code)
                            fail(context.getString(R.string.psn_login_web_http, code))
                        } else if ((code == 401 || code == 403 || code == 429 || code >= 500) &&
                            seenSubresourceStatuses.add(code)) {
                            // A sign-in API can fail even when the main HTML returns HTTP 200.
                            PsnDiag.log("PSN embedded sign-in: subresource HTTP " + code)
                        }
                    }
                    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                        handler.cancel()
                        PsnDiag.log("PSN embedded sign-in: TLS certificate validation failed (cancelled)")
                        fail(context.getString(R.string.psn_login_web_tls))
                    }
                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                        PsnDiag.log("PSN embedded sign-in: WebView renderer ended, crashed=" + detail.didCrash())
                        fail(context.getString(R.string.psn_login_web_renderer))
                        // Compose removes this view when the failure state is displayed.
                        return true
                    }
                }
                loadUrl(PsnAuth.loginUrl)
            }
        },
        onRelease = { view ->
            if (isTv) runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(view, false) }
            view.destroy()
        },
        update = { }
    )
}
