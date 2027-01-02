// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.common

import java.io.File

/**
 * Enmascara secretos (Session ID, regist key, morning, nonce, PIN, account id, tokens y volcados hex)
 * en texto de log antes de mostrarlo o compartirlo. Idempotente.
 *
 * Startup ANR dumps can be huge. Redaction is bounded so a previous-exit import
 * can never pin the process in regex work, and every pattern is compiled once.
 */
object LogRedactor
{
	const val MASK = "[REDACTED]"
	const val HEXDUMP_MARK = "[hexdump omitido]"
	const val MAX_INPUT_CHARS = 200_000
	const val MAX_LINE_CHARS = 2_000

	// Fuente del formato: lib/src/log.c, chiaki_log_hexdump.
	private val hexdumpHeader = Regex("""offset\s+0\s+1\s+2\s+3\s+4\s+5\s+6\s+7\s+8\s+9\s+a\s+b\s+c\s+d\s+e\s+f(\s+0123456789abcdef)?\s*$""")
	private val hexdumpRow = Regex("""(^|\s)[0-9a-f]{1,6}\s+(?:[0-9a-fA-F]{2}\s+){8,}""")

	private val sessionId = Regex("""(Session Id\s*:?\s*)(\S+)""", RegexOption.IGNORE_CASE)

	private const val keys = """regist[_\s-]?key|rp[_-]?regist[_-]?key|rp[_-]?key(?:[_-]?type)?|morning|nonce|pin|login[_\s-]?pin|""" +
		"""(?:psn[_\s-]?)?account[_\s-]?id|(?:access|refresh|id|auth)?[_\s-]?token|authorization|password|secret|session[_-]?id|cookie|npsso|duid|psn[_-]?token|online[_\\s-]?id|context[_\\s-]?id|device[_\\s-]?id"""
	private val keyValue = Regex(
		"""(?<![A-Za-z0-9_])((?:$keys)["']?\s*[:=]\s*["']?)(\[REDACTED\]|[^\s,;&"'}\]]+)""",
		RegexOption.IGNORE_CASE)

	private val oauthPath = Regex("""(?i)(/oauth/token/)(?!\[REDACTED\])[^/?\s"]+""")
    private val jwt = Regex("""\beyJ[A-Za-z0-9._-]{10,}""")
	private val longHex = Regex("""(?<![0-9A-Za-z])[0-9a-fA-F]{32,}(?![0-9A-Za-z])""")
	private val cookieHeader = Regex("""(?i)\b((?:set-cookie|cookie|authorization)\s*[:=]\s*).*""")
	private val websocketHeader = Regex("""(?i)\b((?:sec-websocket-key|sec-websocket-accept)\s*:\s*).*""")
	private val uuid = Regex("""(?i)\b[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}\b""")
	private val pushHost = Regex("""(?i)\b\d{1,3}(?:-\d{1,3}){3}(?=-pushcl\b)""")
	private val ipv6 = Regex("""(?i)(?<![0-9a-f:])(?:[0-9a-f]{0,4}:){2,}[0-9a-f]{0,4}(?![0-9a-f:])""")
	private val bearer = Regex("""(?i)(\b(?:bearer|basic)\s+)[A-Za-z0-9._~+/=-]+""")
	private val querySecret = Regex("""(?i)([?&](?:code|state|access_token|refresh_token|id_token)=)[^&\s]+""")
	private val sessionPath = Regex("""(?i)(/(?:remotePlaySessions|sessions)/)(?!\[REDACTED\])[^/\s?]+""")
	private val mac = Regex("""(?i)(?:[0-9a-f]{2}:){5}[0-9a-f]{2}""")
	private val ipv4 = Regex("""(?<!\d)(?:\d{1,3}\.){3}\d{1,3}(?!\d)""")

	fun bound(text: String): String =
		if(text.length <= MAX_INPUT_CHARS) text else text.take(MAX_INPUT_CHARS) + "\n[log excerpt truncated]"

	fun redact(text: String): String = buildString {
		redactLines(bound(text).lineSequence(), this)
	}

	/** Full session exports use bounded work per line, without the crash-preview cap. */
	fun redactSession(text: String): String = buildString {
		redactLines(text.lineSequence(), this)
	}

	internal fun redactLines(lines: Sequence<String>, out: Appendable) {
		var first = true
		var lastWasHexdump = false
		for(rawLine in lines) {
			val line = if(rawLine.length <= MAX_LINE_CHARS) rawLine else "[oversized diagnostic line omitted]"
			val hex = line == HEXDUMP_MARK || hexdumpHeader.containsMatchIn(line) || hexdumpRow.containsMatchIn(line)
			if(hex && lastWasHexdump) continue
			if(!first) out.append('\n')
			first = false
			out.append(if(hex) HEXDUMP_MARK else redactLine(line))
			lastWasHexdump = hex
		}
	}

	private fun redactLine(line: String): String
	{
		// Fail closed for structured payloads, including escaped nested JSON.
		if(line.contains('{') || line.contains("\\\"") || line.trimStart().startsWith("\"") || line.trimStart().startsWith("}"))
			return "[structured diagnostic payload omitted]"
		var s = cookieHeader.replace(line) { it.groupValues[1] + MASK }
		s = websocketHeader.replace(s) { it.groupValues[1] + MASK }
		s = uuid.replace(s, MASK)
		s = pushHost.replace(s, MASK)
		s = ipv6.replace(s) {
			// Avoid ordinary clock timestamps; redact compressed or long IPv6 forms.
			if(it.value.contains("::") || it.value.count { ch -> ch == ':' } >= 3) MASK else it.value
		}
		// Transport credentials may appear outside named headers (e.g. OAuth URL paths).
		s = bearer.replace(s) { it.groupValues[1] + MASK }
		s = querySecret.replace(s) { it.groupValues[1] + MASK }
        s = oauthPath.replace(s) { it.groupValues[1] + MASK }
        s = jwt.replace(s, MASK)
		s = sessionPath.replace(s) { it.groupValues[1] + MASK }
		s = sessionId.replace(s) { it.groupValues[1] + MASK }
		s = keyValue.replace(s) { it.groupValues[1] + MASK }
		s = mac.replace(s, MASK)
		s = ipv4.replace(s, MASK)
		s = longHex.replace(s, MASK)
		return s
	}

	/** Escribe una copia redactada de [source] en [destination] y la devuelve. */
	fun redactFile(source: File, destination: File): File
	{
		destination.parentFile?.mkdirs()
		source.bufferedReader().use { reader ->
			destination.bufferedWriter().use { writer -> redactLines(reader.lineSequence(), writer) }
		}
		return destination
	}
}

