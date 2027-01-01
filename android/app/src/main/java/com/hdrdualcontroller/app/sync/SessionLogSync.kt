// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.sync

import java.io.File
import java.io.Reader
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Separate bounded encrypted wire format; old peers cannot acknowledge it. */
internal object SessionLogSync {
    const val BUNDLE_HEADER = "First Sin Universal Sync diagnostic bundle v1"
    const val MAX_BYTES = 4_000_000
    fun isBundle(text: String): Boolean = text.startsWith(BUNDLE_HEADER + "\n")

    /** Build one complete report with named sections. Reject oversized reports instead of truncating. */
    fun bundleText(sections: List<Pair<String, String>>): String {
        require(sections.isNotEmpty())
        val result = buildString {
            appendLine(BUNDLE_HEADER)
            sections.forEach { (name, contents) ->
                require(name.isNotBlank() && name.none { it == '\n' || it == '\r' })
                appendLine()
                appendLine("== " + name + " ==")
                appendLine(contents)
            }
        }
        check(result.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) {
            "Complete diagnostic bundle exceeds 4 MB; select all local logs and use QR download or Save to Downloads."
        }
        return result
    }
    // Independently cap imported reports; never displace retained local sessions.
    // Duplicate imports succeed without consuming additional storage.
    private const val MAX_RECEIVED_REPORTS = 16

    @Synchronized
    fun storeReceived(directory: File, text: String, stillAllowed: () -> Boolean): Boolean {
        require(text.toByteArray(Charsets.UTF_8).size in 1..MAX_BYTES)
        check(stillAllowed())
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        val prefix = if(isBundle(text)) "chiaki_session_synced_bundle_" else "chiaki_session_synced_"
        directory.mkdirs()
        val file = File(directory, prefix + digest + ".log")
        if(file.exists()) return true
        if(directory.listFiles().orEmpty().count { it.name.startsWith("chiaki_session_synced_") && it.extension == "log" } >= MAX_RECEIVED_REPORTS)
            return false
        val temp = File.createTempFile("sync-", ".tmp", directory)
        try {
            temp.writeText(text)
            check(stillAllowed())
            check(temp.renameTo(file) || file.exists())
        } finally { temp.delete() }
        return true
    }

    /** Bound command parsing before allocating the authenticated transfer body. */
    fun readHeader(reader: Reader): String? {
        val header = StringBuilder()
        repeat(512) {
            val next = reader.read()
            if(next < 0) return null
            if(next == 10) return header.toString().trimEnd('\r')
            header.append(next.toChar())
        }
        return null
    }

    const val MAX_WIRE = 5_334_000
    private const val NONCE_BYTES = 12
    private val aad = "FirstSin-session-log-v1".toByteArray(Charsets.UTF_8)
    private fun key(secret: String) = SecretKeySpec(
        MessageDigest.getInstance("SHA-256").digest(("firstsin-log-v1:" + secret).toByteArray(Charsets.UTF_8)), "AES")

    fun seal(secret: String, text: String): String {
        val body = text.toByteArray(Charsets.UTF_8)
        require(body.isNotEmpty() && body.size <= MAX_BYTES)
        val nonce = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(secret), GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        return Base64.getEncoder().encodeToString(nonce + cipher.doFinal(body))
    }

    fun open(secret: String, wire: String): String {
        require(wire.length <= MAX_WIRE)
        val raw = Base64.getDecoder().decode(wire)
        require(raw.size in (NONCE_BYTES + 17)..(MAX_BYTES + NONCE_BYTES + 16))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(secret), GCMParameterSpec(128, raw.copyOfRange(0, NONCE_BYTES)))
        cipher.updateAAD(aad)
        return cipher.doFinal(raw.copyOfRange(NONCE_BYTES, raw.size)).toString(Charsets.UTF_8)
    }

    fun receipt(secret: String, wire: String): String = UniversalSyncProtocol.hmac(secret, "LOGSYNC-OK:" + wire)
}

/** QR only prefills pairing fields; never follows arbitrary URLs or imports auth. */
internal object SyncPairQr {
    fun encode(host: String, code: String): String? =
        if(isLocalHost(host) && code.matches(Regex("[0-9]{6}"))) "FIRSTSIN-SYNC1:$host:$code" else null

    fun decode(text: String): Pair<String, String>? {
        val parts = text.trim().split(':')
        if(parts.size != 3 || parts[0] != "FIRSTSIN-SYNC1" ||
            !isLocalHost(parts[1]) || !parts[2].matches(Regex("[0-9]{6}"))) return null
        return parts[1] to parts[2]
    }

    private fun isLocalHost(host: String): Boolean {
        val parts = host.split('.')
        if(parts.size != 4 || parts.any { !it.matches(Regex("[0-9]{1,3}")) }) return false
        val n = parts.map { it.toInt() }
        return n.all { it in 0..255 } && (n[0] == 10 ||
            (n[0] == 172 && n[1] in 16..31) || (n[0] == 192 && n[1] == 168))
    }
}

