// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.psn

import java.io.BufferedInputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** Short-lived LAN helper so a phone on the same Wi-Fi can paste the Sony redirect URL. */
internal class PsnPhonePasteServer(
	private val lanIp: String,
	private val onPaste: (String) -> Unit
) {
	val nonce: String = randomNonce()
	@Volatile var port: Int = 0
		private set
	val url: String get() = "http://$lanIp:$port/$nonce"

	private val running = AtomicBoolean(false)
	private var server: ServerSocket? = null
	private var worker: Thread? = null

	fun start() {
		if(!running.compareAndSet(false, true)) return
		val socket = ServerSocket()
		socket.reuseAddress = true
		socket.bind(InetSocketAddress(InetAddress.getByName(lanIp), 0))
		server = socket
		port = socket.localPort
		worker = thread(name = "psn-phone-paste", isDaemon = true) {
			while(running.get()) {
				val client = try { socket.accept() } catch(_: Exception) { break }
				try { handle(client) } catch(_: Exception) { }
				finally { runCatching { client.close() } }
			}
		}
		PsnDiag.log("PSN phone paste helper listening on LAN port " + port)
	}

	fun stop() {
		if(!running.compareAndSet(true, false) && server == null) return
		running.set(false)
		runCatching { server?.close() }
		server = null
		worker = null
		port = 0
	}

	private fun handle(client: Socket) {
		client.soTimeout = 8_000
		val input = BufferedInputStream(client.getInputStream())
		val request = readHttp(input) ?: return
		val path = request.path.substringBefore('?')
		if(path != "/$nonce") {
			write(client, 404, "Not found")
			return
		}
		when(request.method) {
			"GET" -> write(client, 200, FORM_HTML, "text/html; charset=utf-8")
			"POST" -> {
				val pasted = formField(request.body, "paste") ?: request.body.trim()
				if(PsnLoginPaste.codeFrom(pasted) == null) {
					write(client, 400, "That paste has no sign-in code.", "text/plain; charset=utf-8")
					return
				}
				write(client, 200, SENT_HTML, "text/html; charset=utf-8")
				stop()
				onPaste(pasted)
			}
			else -> write(client, 405, "Method not allowed")
		}
	}

	companion object {
		fun lanIpv4(): String? = try {
			NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
				.filter { it.isUp && !it.isLoopback }
				.flatMap { it.inetAddresses.toList() }
				.filterIsInstance<Inet4Address>()
				.firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
				?.hostAddress
		} catch(_: Exception) { null }

		internal data class HttpRequest(val method: String, val path: String, val body: String)

		internal fun readHttp(input: BufferedInputStream): HttpRequest? {
			val headerBytes = readUntilHeadersEnd(input) ?: return null
			val headerText = headerBytes.toString(StandardCharsets.US_ASCII)
			val lines = headerText.split("\r\n")
			val start = lines.firstOrNull()?.split(' ') ?: return null
			if(start.size < 2) return null
			val method = start[0].uppercase()
			val path = start[1]
			val length = lines.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
				?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
			if(length < 0 || length > 8192) return null
			val body = if(length == 0) "" else {
				val buf = ByteArray(length)
				var off = 0
				while(off < length) {
					val n = input.read(buf, off, length - off)
					if(n < 0) break
					off += n
				}
				buf.copyOf(off).toString(StandardCharsets.UTF_8)
			}
			return HttpRequest(method, path, body)
		}

		internal fun formField(body: String, name: String): String? {
			if(body.isBlank()) return null
			return body.split('&').firstNotNullOfOrNull { pair ->
				val idx = pair.indexOf('=')
				val key = urlDecode(if(idx < 0) pair else pair.substring(0, idx))
				if(key != name) null
				else urlDecode(if(idx < 0) "" else pair.substring(idx + 1))
			}
		}

		private fun urlDecode(value: String) =
			URLDecoder.decode(value.replace('+', ' '), StandardCharsets.UTF_8.name())

		private fun readUntilHeadersEnd(input: BufferedInputStream): ByteArray? {
			val out = ArrayList<Byte>(512)
			var match = 0
			val end = byteArrayOf(13, 10, 13, 10)
			while(out.size < 8192) {
				val b = input.read()
				if(b < 0) return null
				out.add(b.toByte())
				match = if(b.toByte() == end[match]) match + 1 else if(b == 13) 1 else 0
				if(match == 4) return out.toByteArray()
			}
			return null
		}

		private fun write(client: Socket, status: Int, body: String, type: String = "text/plain; charset=utf-8") {
			val bytes = body.toByteArray(StandardCharsets.UTF_8)
			val reason = when(status) {
				200 -> "OK"
				400 -> "Bad Request"
				404 -> "Not Found"
				405 -> "Method Not Allowed"
				else -> "Error"
			}
			val header = "HTTP/1.1 $status $reason\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
			client.getOutputStream().use { out ->
				out.write(header.toByteArray(StandardCharsets.US_ASCII))
				out.write(bytes)
				out.flush()
			}
		}

		private fun randomNonce(): String {
			val bytes = ByteArray(16)
			SecureRandom().nextBytes(bytes)
			return bytes.joinToString("") { "%02x".format(it) }
		}

		private const val FORM_HTML = """<!doctype html>
<html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>First Sin PSN sign-in</title>
<style>
body{font-family:sans-serif;margin:0;padding:20px;background:#10141c;color:#f4f7fb}
h1{font-size:22px} p{color:#c5d0de}
textarea,button{width:100%;font-size:16px;box-sizing:border-box}
textarea{min-height:140px;padding:12px;border-radius:10px;border:0}
button{margin-top:14px;padding:14px;border:0;border-radius:10px;background:#5cffff;color:#102028;font-weight:700}
</style></head><body>
<h1>Paste the Sony redirect URL here</h1>
<p>After PlayStation sign-in, copy the redirect address (or the code) and send it to the TV.</p>
<form method="POST">
<textarea name="paste" autocomplete="off" autocapitalize="off" spellcheck="false" placeholder="Paste the Sony redirect URL here"></textarea>
<button type="submit">Send to TV</button>
</form>
</body></html>"""

		private const val SENT_HTML = """<!doctype html>
<html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Sent to TV</title>
<style>body{font-family:sans-serif;padding:20px;background:#10141c;color:#f4f7fb}</style>
</head><body><h1>Sent to TV</h1><p>You can close this page. First Sin is finishing PSN sign-in.</p></body></html>"""
	}
}
