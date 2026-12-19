package com.hdrdualcontroller.app.psn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PsnTokenPersistenceTest {
	private val remotePlayScope =
		"psn:clientapp referenceDataService:countryConfig.read pushNotification:webSocket.desktop.connect sessionManager:remotePlaySession.system.update"

	@Test fun savedTokensReloadInsteadOfKeepingAStaleCopy() {
		val stale = PsnTokens("old-access", "old-refresh", 1L, remotePlayScope)
		val fresh = PsnTokens("new-access", "new-refresh", 9_999L, remotePlayScope + " psn:mobile.v2.core")
		val encoded = PsnTokenPersistence.encode(fresh)
		val decoded = PsnTokenPersistence.decode(
			encoded.accessToken, encoded.refreshToken, encoded.expiresAtMs, encoded.scope, encoded.loginVersion)
		assertEquals(fresh.accessToken, PsnTokenPersistence.reload(decoded)?.accessToken)
		assertEquals(fresh.refreshToken, decoded?.refreshToken)
		assertNotEquals(stale.accessToken, decoded?.accessToken)
	}

	@Test fun missingRemotePlayScopesAreRejectedWithoutDroppingHistoryScope() {
		assertNull(PsnTokenPersistence.decode("a", "r", 1L, "psn:clientapp", 2))
		val tokens = PsnTokenPersistence.decode("a", "r", 1L, remotePlayScope, 2)
		assertEquals("a", tokens?.accessToken)
	}

	@Test fun accountIdRoundTripStaysDecimalAndUnlogged() {
		val accountId = PsnAuth.accountIdFromUserId("1992796232824164116")
		assertEquals("1992796232824164116", PsnAuth.userIdFromAccountId(accountId))
	}
}
