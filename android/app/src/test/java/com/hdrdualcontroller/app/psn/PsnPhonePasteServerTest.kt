// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream

class PsnPhonePasteServerTest {
	@Test fun parsesFormPostWithoutKeepingSecretsInTheRequestPath() {
		val body = "paste=https%3A%2F%2Fremoteplay.dl.playstation.net%2Fremoteplay%2Fredirect%3Fcode%3Dabc12345"
		val raw = "POST /sessionnonce HTTP/1.1\r\nHost: 192.168.1.8\r\nContent-Type: application/x-www-form-urlencoded\r\nContent-Length: ${body.length}\r\n\r\n$body"
		val request = PsnPhonePasteServer.readHttp(BufferedInputStream(ByteArrayInputStream(raw.toByteArray())))
		assertEquals("POST", request!!.method)
		assertEquals("/sessionnonce", request.path)
		assertEquals(
			"https://remoteplay.dl.playstation.net/remoteplay/redirect?code=abc12345",
			PsnPhonePasteServer.formField(request.body, "paste"))
	}

	@Test fun rejectsOversizedBodies() {
		val raw = "POST /n HTTP/1.1\r\nContent-Length: 9000\r\n\r\n"
		assertNull(PsnPhonePasteServer.readHttp(BufferedInputStream(ByteArrayInputStream(raw.toByteArray()))))
	}
}
