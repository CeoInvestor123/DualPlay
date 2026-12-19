// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import android.net.Uri
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** NIXANI: OAuth tokens kept (encrypted) for away-from-home play; expiresAtMs is wall-clock time. */
data class PsnTokens(val accessToken: String, val refreshToken: String, val expiresAtMs: Long, val scope: String = "")

data class PsnAccount(val accountId: String, val onlineId: String?, val tokens: PsnTokens? = null)

/**
 * Login de PSN para obtener el Account ID que pide el registro.
 *
 * Portado de gui/src/psnaccountid.cpp y gui/src/psnaccountid.h (chiaki-ng de escritorio): mismo client id,
 * redirect y endpoint de token. Es un endpoint no oficial de Sony y puede cambiar sin aviso.
 *
 * DUALPLAY: usa solo el scope `psn:clientapp` (suficiente para leer `user_id`; el escritorio pide más scopes
 * porque también conecta por Internet). No se guarda ningún token: solo el Account ID resultante.
 */
object PsnAuth
{
	// Credenciales públicas del cliente "Remote Play" de Windows, idénticas a las de chiaki-ng de escritorio.
	private const val CLIENT_ID = "ba495a24-818c-472b-b12d-ff231c1b5745"
	private const val CLIENT_SECRET = "mvaiZkRsAsI1IBkY"
	private const val TOKEN_URL = "https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/token"
	const val REDIRECT_PAGE = "https://remoteplay.dl.playstation.net/remoteplay/redirect"
	// NIXANI: same scopes as chiaki-ng desktop (gui/include/psnaccountid.h), needed for PSN Remote Play over the Internet.
	// Game-history uses a separate PS App OAuth client; never add psn:mobile.v2.core to this Remote Play client.
	internal const val REMOTE_PLAY_SCOPE =
		"psn:clientapp referenceDataService:countryConfig.read pushNotification:webSocket.desktop.connect sessionManager:remotePlaySession.system.update"
	private const val SCOPE = REMOTE_PLAY_SCOPE
	private val SCOPE_ENCODED = SCOPE.replace(" ", "%20")

	/** Scope entries the push websocket / session manager need; stored tokens lacking any of them are discarded. */
	val REQUIRED_SCOPES = listOf("pushNotification:webSocket.desktop.connect", "sessionManager:remotePlaySession.system.update")

	fun requestedScope() = SCOPE
	fun loginUrlContainsHistoryScope(url: String = loginUrlFor("0000000700410080" + "00".repeat(16))) =
		url.contains("psn:mobile.v2.core") || url.contains("psn%3Amobile.v2.core")
	fun remotePlayScopeIsClean() =
		!SCOPE.contains("psn:mobile.v2.core") && !loginUrlContainsHistoryScope()

	// NIXANI: chiaki-ng desktop appends "duid=<client device id>&" to the authorize URL (QmlBackend::psnLoginUrl:
	// chiaki_holepunch_generate_client_device_uid = DUID_PREFIX + 16 random bytes as hex). Without it the issued token is
	// not tied to a client device and the push websocket answers 403. A fresh id per login URL, as on desktop.
	private const val DUID_PREFIX = "0000000700410080"
	fun newClientDuid(): String
	{
		val random = ByteArray(16)
		java.security.SecureRandom().nextBytes(random)
		return DUID_PREFIX + random.joinToString("") { "%02x".format(it) }
	}

	val loginUrl: String get() = loginUrlFor(newClientDuid())

	fun loginUrlFor(duid: String): String =
		"https://auth.api.sonyentertainmentnetwork.com/2.0/oauth/authorize" +
			"?service_entity=urn:service-entity:psn&response_type=code&client_id=$CLIENT_ID" +
			"&redirect_uri=$REDIRECT_PAGE&scope=$SCOPE_ENCODED&request_locale=en_US&ui=pr&service_logo=ps" +
			"&layout_type=popup&smcid=remoteplay&prompt=always&PlatformPrivacyWs1=minimal&duid=$duid&"

	fun isRedirect(url: String?) = url != null && url.startsWith(REDIRECT_PAGE)

	/** Extrae el parámetro `code` de la URL de redirect; null si no hay. */
	fun extractCode(url: String): String? =
		try { Uri.parse(url).getQueryParameter("code")?.takeIf { it.isNotEmpty() } }
		catch(_: Exception) { null }

	/** `user_id` (decimal) -> Account ID: 8 bytes little-endian en base64, como en psnaccountid.cpp. */
	fun accountIdFromUserId(userId: String): String
	{
		val bytes = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(userId.toLong()).array()
		return Base64.getEncoder().encodeToString(bytes)
	}

	/** Account ID (base64, little-endian) -> decimal user_id for gamelist URLs. Never logged. */
	fun userIdFromAccountId(accountId: String): String? = runCatching {
		val bytes = Base64.getDecoder().decode(accountId)
		if(bytes.size < 8) return null
		ByteBuffer.wrap(bytes, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long.toULong().toString()
	}.getOrNull()

	/**
	 * Blocking: call from Dispatchers.IO. [fallbackAccountId] is the Account ID stored by an earlier sign-in; it is only used if
	 * every token-info lookup fails (see below).
	 */
	fun fetchAccount(code: String, fallbackAccountId: String? = null): Result<PsnAccount> = runCatching {
		val basic = "Basic " + Base64.getEncoder().encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray())

		val body = "grant_type=authorization_code&code=${URLEncoder.encode(code, "UTF-8")}" +
			"&scope=$SCOPE_ENCODED&redirect_uri=$REDIRECT_PAGE&"
		val tokens = step("code exchange") { parseTokens(request("POST", TOKEN_URL, basic, body), "", "sign-in") }
		val token = tokens.accessToken
		// NIXANI: shape of the token only (never the value) in case the path encoding matters.
		PsnDiag.log("access token shape: length=" + token.length + " non-alphanumeric characters=" +
			token.filter { !it.isLetterOrDigit() }.toSet().joinToString("") + " (encoded form " + (if(Uri.encode(token) == token) "identical" else "differs") + ")")

		// chiaki-ng (gui/src/psnaccountid.cpp) asks GET <token endpoint>/<access token> with the client's basic auth and reads user_id.
		// The token is put in the path as is (Qt does not encode it); Android's Uri.encode could change it, so try both, and also
		// the ca.account.sony.com form of the same endpoint. Each attempt is logged (URL with the token redacted, status, body).
		val candidates = linkedSetOf(
			"$TOKEN_URL/${Uri.encode(token)}",
			"$TOKEN_URL/$token",
			"https://ca.account.sony.com/api/authz/v3/oauth/token/$token")
		var info: JSONObject? = null
		var last: Exception? = null
		for(url in candidates)
		{
			try { info = JSONObject(request("GET", url, basic, null)); break }
			catch(e: PsnHttpException) { last = e; PsnDiag.logError("token info lookup failed with HTTP " + e.httpCode + ", trying the next form") }
			catch(e: org.json.JSONException) { last = e; PsnDiag.logError("token info response is not valid JSON", e) }
		}
		if(info == null)
		{
			// The account ID does not change for an account, so the one saved at the first sign-in is still good.
			if(fallbackAccountId != null)
			{
				PsnDiag.logError("token info unavailable (" + (last?.message ?: "?") + "); keeping the Account ID stored by the earlier sign-in")
				return@runCatching PsnAccount(fallbackAccountId, null, tokens)
			}
			throw (last ?: IOException("token info lookup failed"))
		}
		// NIXANI: log which fields the token info has (names, scope, client, expiry; no user ids) to check the grant.
		PsnDiag.log("token info: fields=" + info.keys().asSequence().toList() + " scope='" + info.optString("scope") + "' scopes='" + info.optString("scopes") +
			"' client_id=" + info.optString("client_id") + " expires_in=" + info.optString("expires_in") + " duid='" + info.optString("duid") + "'")
		PsnAccount(accountIdFromUserId(info.getString("user_id")), info.optString("online_id").takeIf { it.isNotEmpty() }, tokens)
	}

	/** Runs one request step; an HTTP error is rethrown with the step name so the error shown says which call failed. */
	private fun <T> step(name: String, block: () -> T): T =
		try { block() } catch(e: PsnHttpException) { throw PsnHttpException(e.httpCode, name) }

	/** NIXANI: refresh token -> new tokens (body as chiaki-ng gui/src/psntoken.cpp). Blocking. */
	fun refresh(refreshToken: String): PsnTokens
	{
		val basic = "Basic " + Base64.getEncoder().encodeToString("$CLIENT_ID:$CLIENT_SECRET".toByteArray())
		val body = "grant_type=refresh_token&refresh_token=${URLEncoder.encode(refreshToken, "UTF-8")}" +
			"&scope=$SCOPE_ENCODED&redirect_uri=$REDIRECT_PAGE&"
		return parseTokens(request("POST", TOKEN_URL, basic, body), refreshToken, "refresh")
	}

	private fun parseTokens(json: String, previousRefresh: String, what: String): PsnTokens
	{
		val o = JSONObject(json)
		val access = o.getString("access_token")
		val refresh = o.optString("refresh_token").ifEmpty { previousRefresh }
		val scope = o.optString("scope")
		// NIXANI: redacted diagnostics of the token response (values are never logged, only lengths, scope and expiry).
		PsnDiag.log("token response ($what): fields=" + o.keys().asSequence().toList() + " token_type=" + o.optString("token_type") +
			" scope='" + scope + "' expires_in=" + o.optString("expires_in") + " access_token length=" + access.length +
			" refresh_token length=" + refresh.length + (if(scope.isEmpty()) " (no scope field in the response)" else ""))
		val missing = REQUIRED_SCOPES.filter { !scope.split(' ').contains(it) }
		if(scope.isNotEmpty() && missing.isNotEmpty())
			PsnDiag.logError("token response ($what) scope lacks: " + missing)
		return PsnTokens(access, refresh,
			System.currentTimeMillis() + o.optLong("expires_in", 3600L) * 1000L,
			scope.ifEmpty { SCOPE })
	}

	/**
	 * NIXANI: consoles on the account (URL, headers and fields as chiaki_holepunch_list_devices in lib/src/remote/holepunch.c).
	 * platform = "PS5" or "PS4". Blocking. Throws PsnHttpException on HTTP errors.
	 */
	fun listDevices(accessToken: String, platform: String): List<PsnRemoteConsole>
	{
		val url = "https://web.np.playstation.com/api/cloudAssistedNavigation/v2/users/me/clients?platform=$platform&includeFields=device&limit=10&offset=0"
		val json = JSONObject(request("GET", url, "Bearer $accessToken", null, mapOf("Accept-Language" to "jp")))
		val clients = json.optJSONArray("clients") ?: return emptyList()
		val out = ArrayList<PsnRemoteConsole>()
		for(i in 0 until clients.length())
		{
			val c = clients.optJSONObject(i) ?: continue
			val device = c.optJSONObject("device") ?: continue
			val duid = c.optString("duid").lowercase()
			if(duid.length != 64) continue
			val features = device.optJSONArray("enabledFeatures")
			var remotePlay = false
			if(features != null) for(j in 0 until features.length()) if(features.optString(j) == "remotePlay") remotePlay = true
			out.add(PsnRemoteConsole(duid, device.optString("name").ifEmpty { platform }, platform == "PS5", remotePlay))
		}
		return out
	}

	private fun request(method: String, url: String, authorization: String, body: String?, headers: Map<String, String> = emptyMap()): String
	{
		val connection = URL(url).openConnection() as HttpURLConnection
		try
		{
			connection.requestMethod = method
			connection.connectTimeout = 15_000
			connection.readTimeout = 15_000
			connection.setRequestProperty("Authorization", authorization)
			for((k, v) in headers) connection.setRequestProperty(k, v)
			if(body != null)
			{
				connection.doOutput = true
				connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
				connection.outputStream.use { it.write(body.toByteArray(Charsets.US_ASCII)) }
			}
			val code = connection.responseCode
			// NIXANI: diagnostic log of the Sony call (token redacted by PsnDiag); the body is not put in the exception.
			val stream = if(code in 200..299) connection.inputStream else connection.errorStream
			val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
			PsnDiag.http(method, url, code, text)
			if(code != 200)
				throw PsnHttpException(code)
			return text
		}
		catch(e: IOException)
		{
			if(e !is PsnHttpException)
				PsnDiag.logError("HTTP " + method + " " + url + " failed", e)
			throw e
		}
		finally
		{
			connection.disconnect()
		}
	}
}

/** NIXANI: a console from the PSN device list. duid = 64 hex chars. */
data class PsnRemoteConsole(val duid: String, val name: String, val isPS5: Boolean, val remotePlayEnabled: Boolean,
	/** NIXANI v40: the primary-PS4 entry added by PinlessRegistration.withMainPs4 (placeholder duid). */
	val synthetic: Boolean = false)

class PsnHttpException(val httpCode: Int, val stepName: String? = null): IOException(
	(if(java.util.Locale.getDefault().language == "es") "PSN respondió HTTP $httpCode" else "PSN responded with HTTP $httpCode") +
		(if(stepName != null) " ($stepName)" else ""))
