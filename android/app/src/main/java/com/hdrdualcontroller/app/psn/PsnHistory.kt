// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import android.content.Context
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

/**
 * Recently played titles for the signed-in PSN account.
 * The live gamelist host is m.np.playstation.com; m.np.playstation.net no longer resolves.
 * Calls use the isolated PS App history token, never the Remote Play access token.
 */
internal object PsnHistory {
	const val TITLES_ME =
		"https://m.np.playstation.com/api/gamelist/v2/users/me/titles?categories=ps4_game,ps5_native_game,pspc_game&limit=24&offset=0"

	fun titlesUrl(accountDecimal: String) =
		"https://m.np.playstation.com/api/gamelist/v2/users/$accountDecimal/titles?categories=ps4_game,ps5_native_game,pspc_game&limit=24&offset=0"

	fun fetchTitlesJson(context: Context): JSONObject {
		PsnDiag.init(context)
		val store = PsnAccountStore(context)
		val token = PsnHistoryAuth.validToken(context) ?: throw HistoryNotSyncedException()
		return try {
			requestTitles(token, TITLES_ME)
		} catch(e: HistoryHttpException) {
			when(e.code) {
				401 -> {
					PsnDiag.log("PSN history: HTTP 401, refreshing the history token and retrying")
					val refreshed = PsnHistoryAuth.validToken(context, forceRefresh = true)
						?: throw HistoryNotSyncedException()
					requestWithFallback(refreshed, store.accountId)
				}
				403, 404 -> {
					PsnDiag.log("PSN history: HTTP " + e.code + " on users/me/titles, retrying the account titles path")
					requestAccountTitles(token, store.accountId) ?: throw e
				}
				else -> throw e
			}
		}
	}

	fun classify(error: Exception): String = when(error) {
		is HistoryNotSyncedException -> "Sync PSN game history to load account titles"
		is HistoryHttpException -> when(error.code) {
			401 -> "PSN game history needs a sync"
			403 -> "PSN history permission denied"
			404 -> "PSN history endpoint not found"
			429 -> "PSN history rate limited"
			in 500..599 -> "PSN history server error HTTP " + error.code
			else -> "HTTP " + error.code
		}
		is PsnRemote.NotSignedInException -> "Sign in to PSN to load account history"
		is UnknownHostException -> "PSN history host unreachable"
		is SocketTimeoutException -> "PSN history timed out"
		is ConnectException -> "PSN history connection failed"
		is SSLException -> "PSN history TLS failed"
		is org.json.JSONException -> "PSN history response was not usable"
		is IOException -> "PSN history connection failed"
		else -> error.javaClass.simpleName.ifBlank { "PSN history request failed" }
	}

	fun expired(reason: String) = reason == "PSN sign-in expired"

	fun needsSync(reason: String) =
		reason.contains("sync", ignoreCase = true) || reason.contains("history needs", ignoreCase = true)

	private fun requestWithFallback(token: String, accountId: String?): JSONObject =
		try { requestTitles(token, TITLES_ME) }
		catch(e: HistoryHttpException) {
			if(e.code == 403 || e.code == 404) requestAccountTitles(token, accountId) ?: throw e
			else throw e
		}

	private fun requestAccountTitles(token: String, accountId: String?): JSONObject? {
		val decimal = accountId?.let { PsnAuth.userIdFromAccountId(it) } ?: return null
		return requestTitles(token, titlesUrl(decimal))
	}

	private fun requestTitles(token: String, url: String): JSONObject {
		val conn = URL(url).openConnection() as HttpsURLConnection
		try {
			conn.instanceFollowRedirects = true
			conn.connectTimeout = 15_000
			conn.readTimeout = 15_000
			conn.setRequestProperty("Authorization", "Bearer $token")
			conn.setRequestProperty("Accept", "application/json")
			conn.setRequestProperty("Accept-Language", "en-US,en;q=0.8")
			conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) FirstSin RemotePlay")
			val code = conn.responseCode
			PsnDiag.log("PSN history: GET gamelist titles -> HTTP $code")
			if(code != 200) throw HistoryHttpException(code)
			val text = conn.inputStream.bufferedReader().use { it.readText() }
			return JSONObject(text)
		} catch(e: IOException) {
			if(e !is HistoryHttpException)
				PsnDiag.logError("PSN history request failed", e)
			throw e
		} finally {
			conn.disconnect()
		}
	}
}

internal class HistoryHttpException(val code: Int) : IOException("HTTP $code")
internal class HistoryNotSyncedException : IOException("PSN game history is not synced")
