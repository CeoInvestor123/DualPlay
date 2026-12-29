// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.content.Context
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Serves one redacted session report on the local network so a phone can open the TV QR code. */
internal object LogShareServer
{
	@Volatile private var server: ServerSocket? = null

	fun start(context: Context, body: String): String
	{
		stop()
		val socket = try { ServerSocket(0) } catch(t: Exception) {
			throw IllegalStateException("The local log server could not start: ${t.message ?: t.javaClass.simpleName}")
		}
		server = socket
		thread(name = "log-share", isDaemon = true) {
			while(!socket.isClosed) {
				runCatching {
					socket.accept().use { client ->
						val bytes = body.toByteArray()
						val header = "HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
						client.getOutputStream().write(header.toByteArray())
						client.getOutputStream().write(bytes)
					}
				}
			}
		}
		val ip = localIpv4()
			?: throw IllegalStateException("The local log server started, but this device has no Wi-Fi address for the phone to open.")
		return "http://$ip:${socket.localPort}/session-log"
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
			.mapNotNull { it.hostAddress }
			.filter { it != "127.0.0.1" }
		return addresses.firstOrNull { it.startsWith("192.168.") || it.startsWith("10.") || it.startsWith("172.") }
			?: addresses.firstOrNull()
	}
}
