// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.settings

import android.content.Context
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.UUID
import kotlin.concurrent.thread

/** Local, short-lived, token-protected download of a redacted report. */
internal object LogShareServer {
    @Volatile private var server: ServerSocket? = null
    private var owner: Any? = null

    @Synchronized fun start(context: Context, body: String, ownerToken: Any? = null): String {
        stop()
        val ip = localIpv4() ?: error("No local Wi-Fi or Ethernet address for the phone to open.")
        val socket = ServerSocket()
        try {
            socket.bind(InetSocketAddress(InetAddress.getByName(ip), 0))
            socket.soTimeout = 1000
        } catch (e: Exception) {
            socket.close()
            throw e
        }
        val path = "/session-log/${UUID.randomUUID()}"
        val bytes = body.toByteArray(Charsets.UTF_8)
        server = socket
        owner = ownerToken
        val deadline = System.nanoTime() + 300_000_000_000L
        thread(name = "log-share", isDaemon = true) {
            try {
                while (!socket.isClosed && System.nanoTime() < deadline) {
                    runCatching {
                        socket.accept().use { client ->
                            client.soTimeout = 2000
                            val input = client.getInputStream().buffered()
                            fun line(): String {
                                val value = StringBuilder()
                                for (i in 0 until 4096) {
                                    val next = input.read()
                                    if (next == -1 || next == 10) return value.toString().trimEnd('\r')
                                    value.append(next.toChar())
                                }
                                throw java.io.IOException("HTTP line too long")
                            }
                            val request = line()
                            // Read a bounded number of headers before responding.
                            for (i in 0 until 64) {
                                if (line().isEmpty()) break
                            }
                            val method = downloadMethod(request, path)
                            val out = client.getOutputStream()
                            if (method == null) {
                                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            } else {
                                out.write(downloadHeaders(bytes.size).toByteArray(Charsets.US_ASCII))
                                if (method == "GET") out.write(bytes)
                            }
                            out.flush()
                        }
                    }
                }
            } finally {
                runCatching { socket.close() }
            }
        }
        return "http://$ip:${socket.localPort}$path"
    }

    internal fun downloadMethod(request: String, path: String): String? {
        val parts = request.split(' ')
        return if (parts.size == 3 && parts[1] == path &&
            (parts[0] == "GET" || parts[0] == "HEAD") &&
            (parts[2] == "HTTP/1.1" || parts[2] == "HTTP/1.0")) parts[0] else null
    }

    internal fun downloadHeaders(length: Int): String =
        "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n" +
        "Content-Disposition: attachment; filename=\"first_sin_session_log.txt\"\r\n" +
        "Content-Length: $length\r\nCache-Control: no-store\r\n" +
        "X-Content-Type-Options: nosniff\r\nConnection: close\r\n\r\n"

    @Synchronized fun stop(ownerToken: Any? = null) {
        if(ownerToken != null && owner !== ownerToken) return
        runCatching { server?.close() }
        server = null
        owner = null
    }

    private fun localIpv4(): String? = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
        .flatMap { it.inetAddresses.toList() }
        .filterIsInstance<Inet4Address>()
        .firstOrNull { it.isSiteLocalAddress }
        ?.hostAddress
}
