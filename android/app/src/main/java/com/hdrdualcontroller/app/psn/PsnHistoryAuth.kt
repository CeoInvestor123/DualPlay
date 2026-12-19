// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import android.content.Context
import android.webkit.CookieManager
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.util.Base64

/**
 * Isolated PS App OAuth used only for Recently Played (users/me/titles).
 * Remote Play keeps its own client id, scopes and token store.
 * Tokens, cookies, NPSSO and authorization codes are never logged.
 */
internal object PsnHistoryAuth {
	const val CLIENT_ID = "09515159-7237-4370-9b40-3806e67c0891"
	// Public first-party PS App client credential, required for the history token exchange.
	private const val CLIENT_SECRET = "ucPjka5tntB2KqsP"
	const val REDIRECT = "com.scee.psxandroid.scecompcall://redirect"
	const val SCOPE = "psn:mobile.v2.core psn:clientapp"
	const val SSO_COOKIE_URL = "https://ca.account.sony.com/api/v1/ssocookie"
	private const val AUTHORIZE_URL = "https://ca.account.sony.com/api/authz/v3/oauth/authorize"
	private const val TOKEN_URL = "https://ca.account.sony.com/api/authz/v3/oauth/token"
	private val SCOPE_ENCODED = SCOPE.replace(" ", "%20")
	private val NPSSO = Regex("^[A-Za-z0-9._~+/=-]{16,256}$")

	fun loginUrl(): String =
		AUTHORIZE_URL +
			"?access_type=offline&client_id=$CLIENT_ID&redirect_uri=${URLEncoder.encode(REDIRECT, "UTF-8")}" +
			"&response_type=code&scope=$SCOPE_ENCODED"

	fun isRedirect(url: String?): Boolean = try {
		if(url == null) false
		else {
			val actual = URI(url)
			actual.scheme.equals("com.scee.psxandroid.scecompcall", ignoreCase = true) &&
				actual.host.equals("redirect", ignoreCase = true)
		}
	} catch(_: Exception) { false }

	fun extractCode(url: String): String? = try {
		if(!isRedirect(url)) null
		else URI(url).rawQuery?.split('&')?.firstNotNullOfOrNull { pair ->
			val idx = pair.indexOf('=')
			if(idx <= 0) null
			else if(pair.substring(0, idx) == "code") pair.substring(idx + 1).takeIf { it.isNotEmpty() }
			else null
		}
	} catch(_: Exception) { null }

	fun cookieHeaderFromWebView(): String {
		val manager = CookieManager.getInstance()
		val parts = linkedSetOf<String>()
		listOf(
			SSO_COOKIE_URL,
			"https://ca.account.sony.com/",
			"https://my.account.sony.com/",
			"https://auth.api.sonyentertainmentnetwork.com/",
			"https://id.sonyentertainmentnetwork.com/"
		).forEach { url ->
			manager.getCookie(url)?.split(';')?.map { it.trim() }?.filter { it.isNotEmpty() }?.let { parts.addAll(it) }
		}
		return parts.joinToString("; ")
	}

	fun npssoFromCookieHeader(cookieHeader: String?): String? {
		if(cookieHeader.isNullOrBlank()) return null
		return cookieHeader.split(';').firstNotNullOfOrNull { part ->
			val trimmed = part.trim()
			if(!trimmed.startsWith("npsso=", ignoreCase = true)) null
			else trimmed.substringAfter('=').trim().takeIf { NPSSO.matches(it) }
		}
	}

	/** Blocking. Uses the live Sony SSO cookies from the Remote Play WebView. */
	fun trySilentFromCookieHeader(cookieHeader: String?): PsnTokens? {
		if(cookieHeader.isNullOrBlank()) return null
		val npsso = npssoFromCookieHeader(cookieHeader) ?: fetchNpsso(cookieHeader) ?: return null
		return runCatching { exchangeNpsso(npsso) }.getOrNull()
	}

	fun trySilentFromWebView(context: Context): Boolean {
		val tokens = trySilentFromCookieHeader(cookieHeaderFromWebView()) ?: return false
		PsnHistoryStore(context).save(tokens)
		PsnDiag.log("PSN history: silent token acquired from the signed-in Sony session")
		return true
	}

	fun exchangeCode(code: String): PsnTokens {
		val body = "grant_type=authorization_code&code=${URLEncoder.encode(code, "UTF-8")}" +
			"&redirect_uri=${URLEncoder.encode(REDIRECT, "UTF-8")}&token_format=jwt"
		return parseTokens(request("POST", TOKEN_URL, basic(), body, followRedirects = true), "", "history code exchange")
	}

	fun refresh(refreshToken: String): PsnTokens {
		val body = "grant_type=refresh_token&refresh_token=${URLEncoder.encode(refreshToken, "UTF-8")}" +
			"&scope=$SCOPE_ENCODED&token_format=jwt"
		return parseTokens(request("POST", TOKEN_URL, basic(), body, followRedirects = true), refreshToken, "history refresh")
	}

	fun validToken(context: Context, forceRefresh: Boolean = false, minValidityMs: Long = 120_000L): String? {
		val store = PsnHistoryStore(context)
		val tokens = store.tokens ?: return null
		if(!forceRefresh && tokens.expiresAtMs > System.currentTimeMillis() + minValidityMs)
			return tokens.accessToken
		return try {
			val fresh = refresh(tokens.refreshToken)
			store.save(fresh)
			fresh.accessToken
		} catch(e: PsnHttpException) {
			if(e.httpCode in 400..403) store.clear()
			null
		} catch(_: Exception) {
			null
		}
	}

	private fun exchangeNpsso(npsso: String): PsnTokens {
		val location = request(
			"GET", loginUrl(), authorization = null, body = null, followRedirects = false,
			headers = mapOf("Cookie" to "npsso=$npsso"))
		val code = extractCode(location) ?: throw IOException("history authorize redirect missing")
		return exchangeCode(code)
	}

	private fun fetchNpsso(cookieHeader: String): String? = try {
		val json = JSONObject(request(
			"GET", SSO_COOKIE_URL, authorization = null, body = null, followRedirects = true,
			headers = mapOf("Cookie" to cookieHeader, "Accept" to "application/json")))
		json.optString("npsso").takeIf { NPSSO.matches(it) }
	} catch(_: Exception) { null }

	private fun parseTokens(json: String, previousRefresh: String, what: String): PsnTokens {
		val o = JSONObject(json)
		val access = o.getString("access_token")
		val refresh = o.optString("refresh_token").ifEmpty { previousRefresh }
		val scope = o.optString("scope").ifEmpty { SCOPE }
		PsnDiag.log("PSN history token response ($what): expires_in=" + o.optString("expires_in") +
			" access_token length=" + access.length + " refresh_token length=" + refresh.length)
		return PsnTokens(access, refresh, System.currentTimeMillis() + o.optLong("expires_in", 3600L) * 1000L, scope)
	}

	private fun basic() =
		"Basic " + Base64.getEncoder().encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray())

	/**
	 * History HTTP helper. For authorize, [followRedirects] is false and the Location URL is returned
	 * so the code can be read without loading the custom-scheme callback. Bodies are never logged.
	 */
	private fun request(
		method: String,
		url: String,
		authorization: String?,
		body: String?,
		followRedirects: Boolean,
		headers: Map<String, String> = emptyMap()
	): String {
		val connection = URL(url).openConnection() as HttpURLConnection
		try {
			connection.instanceFollowRedirects = followRedirects
			connection.requestMethod = method
			connection.connectTimeout = 15_000
			connection.readTimeout = 15_000
			if(authorization != null) connection.setRequestProperty("Authorization", authorization)
			for((k, v) in headers) connection.setRequestProperty(k, v)
			if(body != null) {
				connection.doOutput = true
				connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
				connection.outputStream.use { it.write(body.toByteArray(Charsets.US_ASCII)) }
			}
			val code = connection.responseCode
			PsnDiag.log("PSN history HTTP $method ${url.substringBefore('?')} -> $code")
			if(!followRedirects && code in 300..399) {
				val location = connection.getHeaderField("Location").orEmpty()
				if(location.isEmpty()) throw PsnHttpException(code, "history authorize")
				return location
			}
			val stream = if(code in 200..299) connection.inputStream else connection.errorStream
			val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
			if(code != 200) throw PsnHttpException(code, "history")
			return text
		} catch(e: IOException) {
			if(e !is PsnHttpException)
				PsnDiag.logError("PSN history HTTP $method failed", e)
			throw e
		} finally {
			connection.disconnect()
		}
	}
}
