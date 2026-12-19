package com.hdrdualcontroller.app.psn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.UnknownHostException

class PsnHistoryTest {
	@Test fun titlesUseTheLivePlaystationComHostAndMe() {
		assertTrue(PsnHistory.TITLES_ME.startsWith("https://m.np.playstation.com/api/gamelist/v2/users/me/titles"))
		assertFalse(PsnHistory.TITLES_ME.contains("playstation.net"))
		assertFalse(PsnHistory.TITLES_ME.contains("account"))
		assertTrue(PsnHistory.titlesUrl("123").contains("/users/123/titles"))
	}

	@Test fun errorsStayInformativeWithoutSecrets() {
		assertEquals("PSN game history needs a sync", PsnHistory.classify(HistoryHttpException(401)))
		assertEquals("Sync PSN game history to load account titles", PsnHistory.classify(HistoryNotSyncedException()))
		assertEquals("PSN history permission denied", PsnHistory.classify(HistoryHttpException(403)))
		assertEquals("PSN history host unreachable", PsnHistory.classify(UnknownHostException("m.np.playstation.net")))
		assertEquals("HTTP 418", PsnHistory.classify(HistoryHttpException(418)))
		assertFalse(PsnHistory.classify(UnknownHostException("token=secret")).contains("secret"))
		assertFalse(PsnHistory.classify(HistoryHttpException(403)).contains("expired"))
		assertFalse(PsnHistory.classify(HistoryHttpException(401)).contains("expired"))
		assertFalse(PsnHistory.classify(HistoryNotSyncedException()).contains("expired"))
	}
}
