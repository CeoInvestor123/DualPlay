// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.content.Context
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.InetAddress
import java.util.UUID
import kotlin.concurrent.thread

/** Serves one redacted session report on the local network so a phone can open the TV QR code. */
internal object LogShareServer
{
	@Volatile private var server: ServerSocket? = null

	fun start(context: Context, body: String): String
	{
		stop()
		val ip = localIpv4() ?: throw IllegalStateException("No local Wi-Fi or Ethernet address for the phone to open.")
		val path = "/session-log/" + UUID.randomUUID().toString()
		val socket = try { ServerSocket(0, 8, InetAddress.getByName(ip)) } catch(t: Exception) {
			throw IllegalStateException("The local log server could not start: ${t.message ?: t.javaClass.simpleName}")
		}
		server = socket
		thread(name = "log-share", isDaemon = true) {
			while(!socket.isClosed) {
				runCatching {
					socket.accept().use { client ->
						client.soTimeout = 3000
						val request = client.getInputStream().bufferedReader().readLine().orEmpty()
						val allowed = request.startsWith("GET $path HTTP/")
						val bytes = if(allowed) body.toByteArray(Charsets.UTF_8) else ByteArray(0)
						val status = if(allowed) "200 OK" else "404 Not Found"
						val header = "HTTP/1.1 $status\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
						client.getOutputStream().write(header.toByteArray())
						client.getOutputStream().write(bytes)
					}
				}
			}
		}
		return "http://$ip:${socket.localPort}$path"
	}

	fun stop()
	{
		runCatching { server?.close() }
		server = null
	}

	private fun localIpv4(): String?
	{
		val addresses = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
			.filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
			.flatMap { it.inetAddresses.toList() }
			.filterIsInstance<Inet4Address>()
			.filter { it.isSiteLocalAddress }
			.mapNotNull { it.hostAddress }
			.filter { it != "127.0.0.1" }
		return addresses.firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }
			?: addresses.firstOrNull()
	}
}
