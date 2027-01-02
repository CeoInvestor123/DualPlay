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
    const val MAX_BUNDLE_BYTES = 32_000_000
    fun isBundle(text: String): Boolean = text.startsWith(BUNDLE_HEADER + "\n")

    /** Build one complete report with named sections. Reject oversized reports instead of truncating. */
    fun bundleText(sections: List<Pair<String, String>>): String {
        require(sections.isNotEmpty())
        return wrapCombinedText(sections.joinToString("\n\n") { (name, contents) ->
            require(name.isNotBlank() && name.none { it == '\n' || it == '\r' })
            "== $name ==\n$contents"
        })
    }

    /** The QR collector's exact combined payload plus the existing wire marker. */
    fun wrapCombinedText(combined: String): String {
        require(combined.isNotBlank())
        val result = withContents(BUNDLE_HEADER + "\n" + combined)
        check(result.toByteArray(Charsets.UTF_8).size <= MAX_BUNDLE_BYTES) {
            "Complete diagnostic bundle exceeds 32 MB; use QR download or Save to Downloads."
        }
        return result
    }
    fun withContents(bundle: String): String {
        val body = bundle.substringAfter('\n').let {
            if(it.startsWith("TABLE OF CONTENTS\n")) it.substringAfter("END TABLE OF CONTENTS\n\n") else it
        }
        val headings = Regex("(?m)^(?:== ([^\\r\\n]+) ==|===== RECEIVER PHONE: redacted nixani-psn-log =====)\\r?$").findAll(body).toList()
        val contents = headings.mapIndexed { i, h ->
            val name = h.groupValues[1].ifEmpty { "RECEIVER PHONE PSN log" }
            val section = body.substring(h.range.last + 1, headings.getOrNull(i+1)?.range?.first ?: body.length).trimStart('\r','\n')
            "$name: ${section.toByteArray(Charsets.UTF_8).size} bytes"
        }
        return BUNDLE_HEADER + "\nTABLE OF CONTENTS\n" + contents.joinToString("\n") + "\nEND TABLE OF CONTENTS\n\n" + body
    }
    // Independently cap imported reports; never displace retained local sessions.
    // Duplicate imports succeed without consuming additional storage.
    private const val MAX_RECEIVED_REPORTS = 16

    @Synchronized
    fun storeReceived(directory: File, text: String, identity: String = text, stillAllowed: () -> Boolean): Boolean {
        require(text.toByteArray(Charsets.UTF_8).size in 1..(if(isBundle(text)) MAX_BUNDLE_BYTES else MAX_BYTES))
        check(stillAllowed())
        directory.mkdirs()
        val file = receivedFile(directory, identity)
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

    fun receivedFile(directory: File, text: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val prefix = if(isBundle(text)) "chiaki_session_synced_bundle_" else "chiaki_session_synced_"
        return File(directory, prefix + digest + ".log")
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

    const val MAX_COMPRESSED_BYTES = 32_100_000
    const val MAX_WIRE = 42_801_000
    private const val NONCE_BYTES = 12
    private val aad = "FirstSin-session-log-v1".toByteArray(Charsets.UTF_8)
    private fun key(secret: String) = SecretKeySpec(
        MessageDigest.getInstance("SHA-256").digest(("firstsin-log-v1:" + secret).toByteArray(Charsets.UTF_8)), "AES")

    fun seal(secret: String, text: String): String = sealBytes(secret, text.toByteArray(Charsets.UTF_8), false)

    private fun sealBytes(secret: String, body: ByteArray, compressed: Boolean): String {
        require(body.isNotEmpty() && body.size <= (if(compressed) MAX_COMPRESSED_BYTES else MAX_BYTES)) { "Encrypted report is too large; use QR download or Save to Downloads." }
        val nonce = ByteArray(NONCE_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(secret), GCMParameterSpec(128, nonce))
        cipher.updateAAD(if(compressed) aad + byteArrayOf(3) else aad)
        return Base64.getEncoder().encodeToString(nonce + cipher.doFinal(body))
    }

    private fun openBytes(secret: String, wire: String, compressed: Boolean): ByteArray {
        require(wire.length <= MAX_WIRE)
        val raw = Base64.getDecoder().decode(wire)
        require(raw.size in (NONCE_BYTES + 17)..((if(compressed) MAX_COMPRESSED_BYTES else MAX_BYTES) + NONCE_BYTES + 16))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(secret), GCMParameterSpec(128, raw.copyOfRange(0, NONCE_BYTES)))
        cipher.updateAAD(if(compressed) aad + byteArrayOf(3) else aad)
        return cipher.doFinal(raw.copyOfRange(NONCE_BYTES, raw.size))
    }

    fun open(secret: String, wire: String): String = openBytes(secret, wire, false).toString(Charsets.UTF_8)

    fun sealCompressed(secret: String, text: String): String {
        require(isBundle(text))
        val body = text.toByteArray(Charsets.UTF_8)
        require(body.size <= MAX_BUNDLE_BYTES)
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(bytes).use { it.write(body) }
        return sealBytes(secret, bytes.toByteArray(), true)
    }

    fun openCompressed(secret: String, wire: String): String {
        val bytes = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPInputStream(openBytes(secret, wire, true).inputStream()).use { input ->
            val buffer = ByteArray(8192)
            while(true) {
                val n = input.read(buffer)
                if(n < 0) break
                require(bytes.size() + n <= MAX_BUNDLE_BYTES) { "Diagnostic expansion limit exceeded" }
                bytes.write(buffer, 0, n)
            }
        }
        return bytes.toString("UTF-8").also { require(isBundle(it)) }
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

