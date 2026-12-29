// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException

/** UDP reachability of discovery and session ports. A silent port is reported as no reply, never as success. */
internal object NetworkCheck
{
	const val SESSION_PORT = 9295
	const val STREAM_PORT = 9296
	const val SENKUSHA_PORT = 9297
	const val DISCOVERY_PS4 = 987
	const val DISCOVERY_PS5 = 9302

	data class PortResult(val address: String, val port: Int, val outcome: String)

	data class Report(val lines: List<String>, val replies: Int, val probes: Int)
	{
		val summary: String get() = when {
			probes == 0 -> "No console address is known yet. Discover the console or add its IP, then check again."
			replies == 0 -> "No console reply reached First Sin. Check that this phone and the console share the home network, including 192.168.1.x and 192.168.4.x."
			else -> "The console replied on $replies of $probes probes. Replies reached First Sin on this network."
		}
	}

	fun discoveryPacket(ps5: Boolean): ByteArray
	{
		val version = if(ps5) "00030010" else "00020020"
		return "SRCH * HTTP/1.1\ndevice-discovery-protocol-version:$version\n".toByteArray(Charsets.US_ASCII)
	}

	fun check(addresses: List<String>, ps5: Boolean, timeoutMs: Int = 700): Report
	{
		val targets = addresses.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
		val results = ArrayList<PortResult>()
		targets.forEach { address ->
			results += probe(address, if(ps5) DISCOVERY_PS5 else DISCOVERY_PS4, discoveryPacket(ps5), timeoutMs, expectReply = true)
			results += probe(address, SESSION_PORT, byteArrayOf(0), timeoutMs, expectReply = false)
			results += probe(address, STREAM_PORT, byteArrayOf(0), timeoutMs, expectReply = false)
			results += probe(address, SENKUSHA_PORT, byteArrayOf(0), timeoutMs, expectReply = false)
		}
		listOf("192.168.1.255", "192.168.4.255").forEach { broadcast ->
			results += probe(broadcast, if(ps5) DISCOVERY_PS5 else DISCOVERY_PS4, discoveryPacket(ps5), timeoutMs, expectReply = true, broadcast = true)
		}
		val replies = results.count { it.outcome.startsWith("reply") }
		val lines = results.map { "${it.address} UDP ${it.port}: ${it.outcome}" }
		return Report(lines, replies, results.size)
	}

	fun replied(address: String, ps5: Boolean, timeoutMs: Int = 700): Boolean =
		probe(address, if(ps5) DISCOVERY_PS5 else DISCOVERY_PS4, discoveryPacket(ps5), timeoutMs, expectReply = true).outcome.startsWith("reply")

	private fun probe(address: String, port: Int, payload: ByteArray, timeoutMs: Int, expectReply: Boolean, broadcast: Boolean = false): PortResult
	{
		return try {
			DatagramSocket().use { socket ->
				socket.broadcast = broadcast
				socket.soTimeout = timeoutMs
				val dest = InetSocketAddress(InetAddress.getByName(address), port)
				socket.send(DatagramPacket(payload, payload.size, dest))
				val buf = ByteArray(2048)
				val incoming = DatagramPacket(buf, buf.size)
				socket.receive(incoming)
				val from = incoming.address?.hostAddress ?: address
				PortResult(address, port, "reply from $from, ${incoming.length} bytes")
			}
		} catch(_: SocketTimeoutException) {
			val silent = if(expectReply) "no reply" else "no reply; the console may ignore this port until a session starts"
			PortResult(address, port, silent)
		} catch(error: Exception) {
			PortResult(address, port, "check failed: ${error.javaClass.simpleName}")
		}
	}
}
