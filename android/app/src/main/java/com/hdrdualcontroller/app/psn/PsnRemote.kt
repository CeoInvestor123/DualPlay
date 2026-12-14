// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import android.content.Context
import android.util.Base64
import android.util.Log
import com.hdrdualcontroller.app.lib.PsnHolepunch
import java.io.File
import java.security.KeyStore
import java.security.cert.X509Certificate

/**
 * NIXANI: away-from-home Remote Play over PSN.
 * Keeps the PSN token fresh, lists the account's consoles and prepares chiaki's curl (CA bundle).
 * All functions block: call them from Dispatchers.IO / a background thread.
 */
object PsnRemote
{
	private const val TAG = "NixaniPSN"

	class NotSignedInException: Exception("Sign in to PSN again to play away from home")

	@Volatile private var caReady = false

	/** Access token, refreshed when it expires in less than 2 minutes. Throws NotSignedInException if there are no tokens. */
	fun validToken(context: Context, forceRefresh: Boolean = false, minValidityMs: Long = 120_000L): String
	{
		val store = PsnAccountStore(context)
		val tokens = store.tokens ?: throw NotSignedInException()
		if(!forceRefresh && tokens.expiresAtMs > System.currentTimeMillis() + minValidityMs)
		{
			PsnDiag.log("using the stored ACCESS token: length=" + tokens.accessToken.length + " (refresh token length=" + tokens.refreshToken.length +
				", not passed to native) expires in " + (tokens.expiresAtMs - System.currentTimeMillis()) / 1000 + " s, scope='" + tokens.scope + "'")
			return tokens.accessToken
		}
		PsnDiag.log("PSN access token expired or forced refresh (expires at " + tokens.expiresAtMs + ", now " + System.currentTimeMillis() + "), refreshing")
		val fresh = try { PsnAuth.refresh(tokens.refreshToken) }
		catch(e: PsnHttpException) { PsnDiag.logError("token refresh failed with HTTP " + e.httpCode); if(e.httpCode in 400..403) throw NotSignedInException() else throw e }
		store.saveTokens(fresh)
		PsnDiag.log("using the refreshed ACCESS token: length=" + fresh.accessToken.length + " expires in " + (fresh.expiresAtMs - System.currentTimeMillis()) / 1000 + " s, scope='" + fresh.scope + "'")
		return fresh.accessToken
	}

	fun isSignedIn(context: Context) = PsnAccountStore(context).tokens != null

	/** PS5 and PS4 consoles registered to the account, with Remote Play enabled first. */
	fun listConsoles(context: Context): List<PsnRemoteConsole>
	{
		// NIXANI: Fast connect: the PS5 and PS4 lists are fetched in parallel.
		fun fetch(token: String): List<PsnRemoteConsole>
		{
			var ps4: List<PsnRemoteConsole> = emptyList()
			val ps4Thread = Thread {
				ps4 = try { PsnAuth.listDevices(token, "PS4") } catch(e: Exception) { Log.w(TAG, "PS4 list failed: " + e.message); emptyList() }
			}
			ps4Thread.start()
			val ps5 = try { PsnAuth.listDevices(token, "PS5") } finally { ps4Thread.join() }
			return ps5 + ps4
		}
		PsnDiag.init(context)
		val list = try { fetch(validToken(context)) }
		catch(e: PsnHttpException) { if(e.httpCode == 401 || e.httpCode == 403) fetch(validToken(context, true)) else throw e }
		for(c in list)
			PsnDiag.log("console: name='${c.name}' type=${if(c.isPS5) "PS5" else "PS4"} remotePlay=${c.remotePlayEnabled} duid=${c.duid}")
		// NIXANI v40: PS4 over PSN always goes to the primary PS4 (no device id needed), so one PS4 entry is shown.
		val ps4Count = list.count { !it.isPS5 }
		val shown = PinlessRegistration.withMainPs4(list).sortedByDescending { it.remotePlayEnabled }
		PsnDiag.log("Connect: PSN list: " + list.count { it.isPS5 } + " PS5, " + ps4Count + " PS4 from PSN; showing the primary PS4 entry (placeholder duid)")
		return shown
	}

	@Volatile private var lastPrewarmMs = 0L

	/**
	 * NIXANI: Fast connect prewarm, called when the app opens (blocking, background thread): exports the CA file, refreshes the
	 * PSN token if it expires within 15 minutes and fetches the STUN server lists, so pressing Play over Internet skips them.
	 */
	fun prewarm(context: Context)
	{
		val app = context.applicationContext
		if(!com.hdrdualcontroller.app.common.Preferences(app).fastConnect || !isSignedIn(app))
			return
		val now = System.currentTimeMillis()
		if(now - lastPrewarmMs < 60_000L)
			return
		lastPrewarmMs = now
		PsnHolepunch.setFastConnect(true)
		val t0 = android.os.SystemClock.elapsedRealtime()
		runCatching { PsnDiag.init(app); ensureCaBundle(app) }
		val t1 = android.os.SystemClock.elapsedRealtime()
		runCatching { validToken(app, minValidityMs = 15 * 60_000L) }.onFailure { Log.w(TAG, "prewarm token refresh failed: " + it.message) }
		val t2 = android.os.SystemClock.elapsedRealtime()
		runCatching { PsnHolepunch.prewarm() }
		val t3 = android.os.SystemClock.elapsedRealtime()
		PsnDiag.log("Connect: prewarm at app open: CA file " + (t1 - t0) + " ms, token " + (t2 - t1) + " ms, STUN lists " + (t3 - t2) + " ms")
		// NIXANI: learn once per network whether a UPnP router answers (a probe takes up to ~7 s, so it is done here and
		// not while the user waits for a connection). Mobile data and already known networks are skipped.
		runCatching {
			val net = NetworkProfile.current(app)
			if(net != null && NetworkProfile.policy(app, net) == NetworkProfile.POLICY_UNKNOWN)
			{
				PsnHolepunch.upnpProbe()
				NetworkProfile.record(app, net)
			}
		}
	}

	/** Account ID bytes (8) for ChiakiConnectInfo.psn_account_id. */
	fun accountIdBytes(context: Context): ByteArray
	{
		val b64 = PsnAccountStore(context).accountId ?: throw NotSignedInException()
		return Base64.decode(b64, Base64.DEFAULT)
	}

	/** chiaki's curl/OpenSSL can't read Android's CA store, so export it once as PEM and point SSL_CERT_FILE at it. */
	fun ensureCaBundle(context: Context)
	{
		if(caReady)
			return
		synchronized(this)
		{
			if(caReady)
				return
			val file = File(context.filesDir, "nixani-cacert.pem")
			val ks = KeyStore.getInstance("AndroidCAStore")
			ks.load(null)
			val sb = StringBuilder()
			for(alias in ks.aliases())
			{
				val cert = ks.getCertificate(alias) as? X509Certificate ?: continue
				sb.append("-----BEGIN CERTIFICATE-----\n")
				sb.append(Base64.encodeToString(cert.encoded, Base64.DEFAULT))
				sb.append("-----END CERTIFICATE-----\n")
			}
			// The pushcl.np.communication.playstation.net websocket servers (addresses like 44-234-166-159-pushcl...) send only their leaf
			// certificate, without the COMODO/Sectigo intermediate. Android's store has the roots but not the intermediates, so they are
			// bundled here; verification stays on and the chain must still end in a root from Android's store.
			var extra = 0
			try
			{
				val text = context.resources.openRawResource(com.hdrdualcontroller.app.R.raw.nixani_extra_ca).bufferedReader().use { it.readText() }
				sb.append(text)
				if(!text.endsWith("\n")) sb.append("\n")
				extra = Regex("BEGIN CERTIFICATE").findAll(text).count()
			}
			catch(e: Exception) { PsnDiag.logError("could not read the bundled intermediate certificates", e) }
			val tmp = File(context.filesDir, "nixani-cacert.pem.tmp")
			tmp.writeText(sb.toString())
			val renamed = tmp.renameTo(file)
			PsnHolepunch.setCaBundle(file.absolutePath)
			PsnDiag.log("CA bundle: " + file.absolutePath + " exists=" + file.exists() + " size=" + file.length() + " bytes, certificates=" + ks.size() + ", rename ok=" + renamed)
			caReady = true
		}
	}
}
