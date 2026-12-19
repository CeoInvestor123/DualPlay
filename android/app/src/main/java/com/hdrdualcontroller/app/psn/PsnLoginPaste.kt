// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Parse a pasted Sony redirect URL or a raw authorization code.
 * Error paths never include the pasted value.
 */
internal object PsnLoginPaste {
	private val rawCode = Regex("^[A-Za-z0-9._~+/=-]{8,1024}$")

	fun codeFrom(pasted: String?, expectedRedirect: String = PsnAuth.REDIRECT_PAGE): String? {
		val text = pasted?.trim().orEmpty()
		if(text.isEmpty()) return null
		if(looksLikeUrl(text)) {
			if(!PsnLoginRedirectPolicy.accepts(text, expectedRedirect)) return null
			return queryParameter(text, "code")?.takeIf { it.isNotEmpty() && rawCode.matches(it) }
		}
		return text.takeIf { rawCode.matches(it) }
	}

	fun invalidMessage() = "That paste has no sign-in code."

	private fun looksLikeUrl(text: String) =
		text.startsWith("https://", ignoreCase = true) || text.startsWith("http://", ignoreCase = true)

	private fun queryParameter(url: String, name: String): String? = try {
		val query = URI(url).rawQuery
		if(query == null) null
		else query.split('&').firstNotNullOfOrNull { pair ->
			val idx = pair.indexOf('=')
			val key = if(idx < 0) pair else pair.substring(0, idx)
			if(!decode(key).equals(name, ignoreCase = false)) null
			else decode(if(idx < 0) "" else pair.substring(idx + 1)).takeIf { it.isNotEmpty() }
		}
	} catch(_: Exception) { null }

	private fun decode(value: String) =
		URLDecoder.decode(value, StandardCharsets.UTF_8.name())
}
