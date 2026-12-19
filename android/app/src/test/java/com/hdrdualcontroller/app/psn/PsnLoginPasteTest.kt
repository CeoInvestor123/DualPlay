// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PsnLoginPasteTest {
	private val redirect = PsnAuth.REDIRECT_PAGE
	private val secret = "v3.s3cr3t-Code_9"

	@Test fun acceptsValidRedirectUrl() {
		assertEquals(secret, PsnLoginPaste.codeFrom("$redirect?code=$secret"))
	}

	@Test fun acceptsRedirectUrlWithExtraQueryParams() {
		assertEquals(secret, PsnLoginPaste.codeFrom("$redirect?cid=1&code=$secret&foo=bar"))
		assertEquals(secret, PsnLoginPaste.codeFrom("  $redirect?code=$secret&state=abc  "))
	}

	@Test fun acceptsRawAuthorizationCode() {
		assertEquals(secret, PsnLoginPaste.codeFrom(secret))
		assertEquals(secret, PsnLoginPaste.codeFrom("  $secret  "))
	}

	@Test fun rejectsBlankAndInvalidInputWithoutLeakingSecrets() {
		assertNull(PsnLoginPaste.codeFrom(null))
		assertNull(PsnLoginPaste.codeFrom(""))
		assertNull(PsnLoginPaste.codeFrom("   "))
		assertNull(PsnLoginPaste.codeFrom("not a code"))
		assertNull(PsnLoginPaste.codeFrom("http://remoteplay.dl.playstation.net/remoteplay/redirect?code=$secret"))
		assertNull(PsnLoginPaste.codeFrom("https://example.org/remoteplay/redirect?code=$secret"))
		assertNull(PsnLoginPaste.codeFrom("$redirect?cid=1"))
		val message = PsnLoginPaste.invalidMessage()
		assertFalse(message.contains(secret))
		assertFalse(message.contains("code="))
		assertFalse(PsnLoginPaste.invalidMessage().contains(secret))
	}
}
