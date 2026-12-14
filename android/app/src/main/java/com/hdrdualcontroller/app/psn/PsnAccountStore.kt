// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Account ID de PSN cifrado con Android Keystore (regla de CLAUDE.md: nada de secretos en claro).
 * Si el archivo no se puede descifrar (p. ej. restaurado desde un backup en otro dispositivo) se descarta.
 */
class PsnAccountStore(context: Context)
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

	val accountId: String? get() = prefs.getString(KEY_ACCOUNT_ID, null)?.takeIf { it.isNotEmpty() }
	val onlineId: String? get() = prefs.getString(KEY_ONLINE_ID, null)?.takeIf { it.isNotEmpty() }

	fun save(account: PsnAccount)
	{
		val edit = prefs.edit().putString(KEY_ACCOUNT_ID, account.accountId).putString(KEY_ONLINE_ID, account.onlineId)
		account.tokens?.let { saveTokensTo(edit, it) }
		edit.apply()
	}

	// NIXANI: OAuth tokens for away-from-home play (encrypted like the Account ID). Null if signed in before this feature.
	val tokens: PsnTokens? get()
	{
		val access = prefs.getString(KEY_ACCESS_TOKEN, null)?.takeIf { it.isNotEmpty() } ?: return null
		val refresh = prefs.getString(KEY_REFRESH_TOKEN, null)?.takeIf { it.isNotEmpty() } ?: return null
		// NIXANI: tokens saved before login v2 (no duid in the authorize URL, scope not recorded) gave 403 on the push websocket:
		// treat them as signed out so the app asks for a new sign-in. Same if the recorded scope lacks a needed entry.
		val version = prefs.getInt(KEY_LOGIN_VERSION, 1)
		val scope = prefs.getString(KEY_SCOPE, null) ?: ""
		val missing = PsnAuth.REQUIRED_SCOPES.filter { !scope.split(' ').contains(it) }
		if(version < LOGIN_VERSION || missing.isNotEmpty())
		{
			if(!loggedInvalid) { loggedInvalid = true; PsnDiag.log("stored PSN tokens ignored: login version=" + version + " (need " + LOGIN_VERSION + ") scope missing=" + missing + "; sign in again") }
			return null
		}
		return PsnTokens(access, refresh, prefs.getLong(KEY_TOKEN_EXPIRY, 0L), scope)
	}
	private var loggedInvalid = false

	fun saveTokens(tokens: PsnTokens)
	{
		val edit = prefs.edit()
		saveTokensTo(edit, tokens)
		edit.commit()
	}

	private fun saveTokensTo(edit: SharedPreferences.Editor, tokens: PsnTokens)
	{
		edit.putString(KEY_ACCESS_TOKEN, tokens.accessToken)
			.putString(KEY_REFRESH_TOKEN, tokens.refreshToken)
			.putLong(KEY_TOKEN_EXPIRY, tokens.expiresAtMs)
			.putString(KEY_SCOPE, tokens.scope)
			.putInt(KEY_LOGIN_VERSION, LOGIN_VERSION)
	}

	fun clear()
	{
		prefs.edit().clear().apply()
	}

	private companion object
	{
		const val FILE_NAME = "psn_account"
		const val KEY_ACCOUNT_ID = "account_id"
		const val KEY_ONLINE_ID = "online_id"
		const val KEY_ACCESS_TOKEN = "access_token"
		const val KEY_REFRESH_TOKEN = "refresh_token"
		const val KEY_TOKEN_EXPIRY = "token_expiry"
		const val KEY_SCOPE = "token_scope"
		const val KEY_LOGIN_VERSION = "login_version"
		const val LOGIN_VERSION = 2
	}
}
