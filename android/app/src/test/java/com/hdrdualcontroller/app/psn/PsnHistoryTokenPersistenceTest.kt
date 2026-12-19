package com.hdrdualcontroller.app.psn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PsnHistoryTokenPersistenceTest {
	private val historyScope = "psn:mobile.v2.core psn:clientapp"
	private val remotePlayScope = PsnAuth.REMOTE_PLAY_SCOPE

	@Test fun historyTokensStaySeparateFromRemotePlayTokens() {
		val history = PsnTokens("history-access", "history-refresh", 8_888L, historyScope)
		val remote = PsnTokens("remote-access", "remote-refresh", 9_999L, remotePlayScope)
		val historyRecord = PsnHistoryTokenPersistence.encode(history)
		val remoteRecord = PsnTokenPersistence.encode(remote)
		val decodedHistory = PsnHistoryTokenPersistence.decode(
			historyRecord.accessToken, historyRecord.refreshToken, historyRecord.expiresAtMs, historyRecord.scope)
		val decodedRemote = PsnTokenPersistence.decode(
			remoteRecord.accessToken, remoteRecord.refreshToken, remoteRecord.expiresAtMs, remoteRecord.scope, remoteRecord.loginVersion)
		assertEquals("history-access", decodedHistory?.accessToken)
		assertEquals("remote-access", decodedRemote?.accessToken)
		assertNotEquals(decodedHistory?.refreshToken, decodedRemote?.refreshToken)
		assertTrue(PsnHistoryTokenPersistence.isolatedFromRemotePlay(historyRecord, remoteRecord))
	}

	@Test fun remotePlayScopeIsRejectedByHistoryStore() {
		assertNull(PsnHistoryTokenPersistence.decode("a", "r", 1L, remotePlayScope))
		assertEquals("a", PsnHistoryTokenPersistence.decode("a", "r", 1L, historyScope)?.accessToken)
	}

	@Test fun historyLoginUrlUsesPsAppClientAndNeverRemotePlayClient() {
		val url = PsnHistoryAuth.loginUrl()
		assertTrue(url.contains(PsnHistoryAuth.CLIENT_ID))
		assertTrue(url.contains("psn:mobile.v2.core") || url.contains("psn%3Amobile.v2.core"))
		assertFalse(url.contains("ba495a24-818c-472b-b12d-ff231c1b5745"))
		assertTrue(PsnHistoryAuth.isRedirect("com.scee.psxandroid.scecompcall://redirect?code=abc"))
		assertFalse(PsnHistoryAuth.isRedirect(PsnAuth.REDIRECT_PAGE + "?code=abc"))
		assertEquals("abc", PsnHistoryAuth.extractCode("com.scee.psxandroid.scecompcall://redirect?code=abc"))
		assertEquals("npsso-value-123456", PsnHistoryAuth.npssoFromCookieHeader("foo=1; npsso=npsso-value-123456; bar=2"))
		assertNull(PsnHistoryAuth.npssoFromCookieHeader("session=only"))
	}
}
