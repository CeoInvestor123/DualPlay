// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Encrypted store for the isolated PS App history tokens.
 * Remote Play tokens stay in [PsnAccountStore] and are never written here.
 */
internal class PsnHistoryStore(context: Context)
{
	private val appContext = context.applicationContext
	private val prefs: SharedPreferences by lazy { open() }

	private fun open(): SharedPreferences
	{
		fun create() = EncryptedSharedPreferences.create(
			appContext,
			FILE_NAME,
			MasterKey.Builder(appContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
			EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
			EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
		return try { create() }
		catch(_: Exception)
		{
			appContext.deleteSharedPreferences(FILE_NAME)
			create()
		}
	}

	val tokens: PsnTokens? get() = PsnHistoryTokenPersistence.decode(
		prefs.getString(KEY_ACCESS, null),
		prefs.getString(KEY_REFRESH, null),
		prefs.getLong(KEY_EXPIRY, 0L),
		prefs.getString(KEY_SCOPE, null))

	fun save(tokens: PsnTokens)
	{
		val encoded = PsnHistoryTokenPersistence.encode(tokens)
		prefs.edit()
			.putString(KEY_ACCESS, encoded.accessToken)
			.putString(KEY_REFRESH, encoded.refreshToken)
			.putLong(KEY_EXPIRY, encoded.expiresAtMs)
			.putString(KEY_SCOPE, encoded.scope)
			.commit()
	}

	fun clear()
	{
		prefs.edit().clear().apply()
	}

	private companion object
	{
		const val FILE_NAME = "psn_history"
		const val KEY_ACCESS = "history_access_token"
		const val KEY_REFRESH = "history_refresh_token"
		const val KEY_EXPIRY = "history_token_expiry"
		const val KEY_SCOPE = "history_token_scope"
	}
}

/** Pure history-token persistence used by [PsnHistoryStore] and unit tests. */
internal object PsnHistoryTokenPersistence {
	data class Record(
		val accessToken: String,
		val refreshToken: String,
		val expiresAtMs: Long,
		val scope: String
	)

	fun encode(tokens: PsnTokens): Record =
		Record(tokens.accessToken, tokens.refreshToken, tokens.expiresAtMs, tokens.scope)

	fun decode(access: String?, refresh: String?, expiresAtMs: Long, scope: String?): PsnTokens? {
		val accessToken = access?.takeIf { it.isNotEmpty() } ?: return null
		val refreshToken = refresh?.takeIf { it.isNotEmpty() } ?: return null
		val recorded = scope ?: ""
		if(!recorded.split(' ').contains("psn:mobile.v2.core")) return null
		return PsnTokens(accessToken, refreshToken, expiresAtMs, recorded)
	}

	fun isolatedFromRemotePlay(history: Record?, remotePlay: PsnTokenPersistence.Record?): Boolean {
		if(history == null || remotePlay == null) return true
		return history.accessToken != remotePlay.accessToken && history.refreshToken != remotePlay.refreshToken
	}
}
