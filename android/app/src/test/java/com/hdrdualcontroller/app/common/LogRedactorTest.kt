// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

import org.junit.Assert.*
import org.junit.Test

class LogRedactorTest
{
	@Test
	fun sessionId()
	{
		val r = LogRedactor.redact("[I] Ctrl received valid Session Id: FAKESESSIONID1234567890ABCDEFGH")
		assertEquals("[I] Ctrl received valid Session Id: [REDACTED]", r)
	}

	@Test
	fun keyValueForms()
	{
		val r = LogRedactor.redact(
			"regist_key: AAAA1111 x\nrp_key=BBBB2222\n{\"morning\":\"CCCC3333\",\"nonce\": \"DDDD4444\"}\n" +
			"PIN: 12345678\naccount_id=ZmFrZWFjY291bnQ=\nAccess_Token = tok_fake_999")
		for(secret in listOf("AAAA1111", "BBBB2222", "CCCC3333", "DDDD4444", "12345678", "ZmFrZWFjY291bnQ=", "tok_fake_999"))
			assertFalse(secret, r.contains(secret))
		assertTrue(r.contains("[structured diagnostic payload omitted]"))
		assertTrue(r.contains("regist_key: [REDACTED] x"))
	}

	@Test
	fun hexdump()
	{
		val text = "start\n[V] offset 0  1  2  3  4  5  6  7  8  9  a  b  c  d  e  f  0123456789abcdef\n" +
			"[V]      0 de ad be ef 00 11 22 33 44 55 66 77 88 99 aa bb ........\n" +
			"[V]     10 de ad be ef 00 11 22 33 44 55 66 77 88 99 aa bb ........\nend"
		assertEquals("start\n[hexdump omitido]\nend", LogRedactor.redact(text))
	}

	@Test
	fun longHexString()
	{
		assertEquals("key [REDACTED]", LogRedactor.redact("key " + "ab12".repeat(8)))
	}

	@Test
	fun normalLinesUntouched()
	{
		val text = "[I] Takion connected\n[I] RTT = 2.830 ms\n[I] pinIncorrect handled\nSession started\nregist done"
		assertEquals(text, LogRedactor.redact(text))
	}

	@Test
	fun transportSecrets()
	{
		val text = "[I] curl IPv6: 2001:db8::cafe\nGET /sessions/12345678-1234-1234-1234-123456789abc\nSec-WebSocket-Key: fakeKey==\n  \"deviceUniqueId\":\"fake-device\"\n[I] 13:54:10"
		val result = LogRedactor.redact(text)
		for(secret in listOf("2001:db8::cafe", "12345678-1234-1234-1234-123456789abc", "fakeKey", "fake-device"))
			assertFalse(result.contains(secret))
		assertTrue(result.contains("13:54:10"))
		assertEquals(result, LogRedactor.redact(result))
	}
	@Test
	fun transportUrlAndBearerSecrets() {
		val text = "Bearer secret-token-123\nGET /remotePlaySessions/opaqueSession123/members/me\nGET /callback?code=fakeCode&state=fakeState"
		val result = LogRedactor.redact(text)
		for(secret in listOf("secret-token-123", "opaqueSession123", "fakeCode", "fakeState"))
			assertFalse(result.contains(secret))
		assertEquals(result, LogRedactor.redact(result))
	}

	@Test
	fun idempotent()
	{
		val text = "Session Id: FAKE123\nnonce=abc\noffset 0  1  2  3  4  5  6  7  8  9  a  b  c  d  e  f\n     0 de ad be ef 00 11 22 33 44 55 66 77 88 99 aa bb\nok"
		val once = LogRedactor.redact(text)
		assertEquals(once, LogRedactor.redact(once))
	}

	@Test
	fun hugeStartupDumpIsBounded()
	{
		val dump = "Authorization: Bearer secret-startup-token\n" + "n".repeat(250_000)
		val result = LogRedactor.redact(dump)
		assertTrue(result.length < dump.length)
		assertFalse(result.contains("secret-startup-token"))
		assertTrue(result.contains("[log excerpt truncated]"))
	}

    @Test fun fullSessionExportRetainsTailAndRedactsSecrets() {
        val input = "[I] ordinary diagnostic\n".repeat(15000) + "PIN: 12345678\n[I] session ended"
        val full = LogRedactor.redactSession(input)
        assertTrue(full.length > LogRedactor.MAX_INPUT_CHARS)
        assertTrue(full.endsWith("[I] session ended"))
        assertFalse(full.contains("12345678"))
        assertEquals(full, LogRedactor.redactSession(full))
        assertTrue(LogRedactor.redact(input).contains("[log excerpt truncated]"))
        val source = java.io.File.createTempFile("synthetic-session", ".log")
        val dest = java.io.File.createTempFile("redacted-session", ".log")
        try {
            source.writeText(input)
            assertEquals(full, LogRedactor.redactFile(source, dest).readText())
        } finally {
            source.delete()
            dest.delete()
        }
    }
    @Test fun universalSyncPsnExtrasRedactTransportCredentials() {
        val source = "GET /oauth/token/opaqueSecretValue\nNPSSO: hiddenValue\nduid=opaqueDeviceValue\nraw eyJsyntheticJWTvalue.aaa.bbb"
        val safe = LogRedactor.redactSession(source)
        for(secret in listOf("opaqueSecretValue", "hiddenValue", "opaqueDeviceValue", "eyJsyntheticJWTvalue.aaa.bbb"))
            assertFalse(safe.contains(secret))
        assertEquals(safe, LogRedactor.redactSession(safe))
    }
}

