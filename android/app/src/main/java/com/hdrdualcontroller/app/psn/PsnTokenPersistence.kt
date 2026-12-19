// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

/**
 * Pure token persistence used by [PsnAccountStore] and unit tests.
 * Values stay in memory here; production writes them through EncryptedSharedPreferences.
 */
internal object PsnTokenPersistence {
	const val KEY_ACCESS = "access_token"
	const val KEY_REFRESH = "refresh_token"
	const val KEY_EXPIRY = "token_expiry"
	const val KEY_SCOPE = "token_scope"
	const val KEY_VERSION = "login_version"
	const val LOGIN_VERSION = 2

	data class Record(
		val accessToken: String,
		val refreshToken: String,
		val expiresAtMs: Long,
		val scope: String,
		val loginVersion: Int
	)

	fun encode(tokens: PsnTokens, loginVersion: Int = LOGIN_VERSION): Record =
		Record(tokens.accessToken, tokens.refreshToken, tokens.expiresAtMs, tokens.scope, loginVersion)

	fun decode(
		access: String?,
		refresh: String?,
		expiresAtMs: Long,
		scope: String?,
		loginVersion: Int,
		requiredScopes: List<String> = PsnAuth.REQUIRED_SCOPES
	): PsnTokens? {
		val accessToken = access?.takeIf { it.isNotEmpty() } ?: return null
		val refreshToken = refresh?.takeIf { it.isNotEmpty() } ?: return null
		val recorded = scope ?: ""
		val missing = requiredScopes.filter { !recorded.split(' ').contains(it) }
		if(loginVersion < LOGIN_VERSION || missing.isNotEmpty()) return null
		return PsnTokens(accessToken, refreshToken, expiresAtMs, recorded)
	}

	/** History and console calls must read the store again after sign-in, never a stale in-memory copy. */
	fun reload(stored: PsnTokens?): PsnTokens? = stored
}
