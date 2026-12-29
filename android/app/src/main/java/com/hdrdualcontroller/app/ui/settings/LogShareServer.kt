// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.content.Context
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Serves one redacted session report on the local network so a phone can open the TV QR code. */
internal object LogShareServer
{
	@Volatile private var server: ServerSocket? = null

	fun start(context: Context, body: String): String?
	{
		stop()
		val socket = ServerSocket(0)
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
		val ip = localIpv4() ?: return null
		return "http://$ip:${socket.localPort}/session-log"
	}

	fun stop()
	{
		runCatching { server?.close() }
		server = null
	}

	private fun localIpv4(): String? =
		NetworkInterface.getNetworkInterfaces()?.toList()?.flatMap { it.inetAddresses.toList() }
			?.firstOrNull { !it.isLoopbackAddress && it is Inet4Address }?.hostAddress
}
