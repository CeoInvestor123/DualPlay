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
 */
internal object PsnHistory {
	const val TITLES_ME =
		"https://m.np.playstation.com/api/gamelist/v2/users/me/titles?categories=ps4_game,ps5_native_game,pspc_game&limit=24&offset=0"

	fun titlesUrl(accountDecimal: String) =
		"https://m.np.playstation.com/api/gamelist/v2/users/$accountDecimal/titles?categories=ps4_game,ps5_native_game,pspc_game&limit=24&offset=0"

	fun fetchTitlesJson(context: Context): JSONObject {
		PsnDiag.init(context)
		return try {
			requestTitles(PsnRemote.validToken(context), TITLES_ME)
		} catch(e: HistoryHttpException) {
			if(e.code == 401 || e.code == 403) {
				PsnDiag.log("PSN history: HTTP " + e.code + ", refreshing the access token and retrying")
				requestTitles(PsnRemote.validToken(context, forceRefresh = true), TITLES_ME)
			} else throw e
		}
	}

	fun classify(error: Exception): String = when(error) {
		is HistoryHttpException -> when(error.code) {
			401, 403 -> "PSN sign-in expired"
			404 -> "PSN history endpoint not found"
			429 -> "PSN history rate limited"
			in 500..599 -> "PSN history server error HTTP " + error.code
			else -> "HTTP " + error.code
		}
		is PsnRemote.NotSignedInException -> "PSN sign-in expired"
		is UnknownHostException -> "PSN history host unreachable"
		is SocketTimeoutException -> "PSN history timed out"
		is ConnectException -> "PSN history connection failed"
		is SSLException -> "PSN history TLS failed"
		is org.json.JSONException -> "PSN history response was not usable"
		is IOException -> "PSN history connection failed"
		else -> error.javaClass.simpleName.ifBlank { "PSN history request failed" }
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
