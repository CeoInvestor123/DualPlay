package com.hdrdualcontroller.app.sync

import org.junit.Assert.*
import org.junit.Test

class SessionLogSyncTest {
    @Test fun receiverAppendUsesStableAuthenticatedOriginalIdentity() {
        val directory = java.nio.file.Files.createTempDirectory("sync-identity").toFile()
        try {
            val original = SessionLogSync.wrapCombinedText("TV diagnostics")
            val augmented = original + "\nPhone diagnostics first receipt\n"
            assertTrue(SessionLogSync.storeReceived(directory, augmented, identity = original) { true })
            assertTrue(SessionLogSync.storeReceived(directory, augmented + "retry", identity = original) { true })
            assertEquals(augmented, SessionLogSync.receivedFile(directory, original).readText())
        } finally { directory.deleteRecursively() }
    }

    @Test fun pairingQrOnlyAllowsLocalAddressesAndSixDigits() {
        val qr = SyncPairQr.encode("192.168.1.20", "012345")!!
        assertEquals("192.168.1.20" to "012345", SyncPairQr.decode(qr))
        assertNull(SyncPairQr.decode("https://example.com"))
        assertNull(SyncPairQr.decode("FIRSTSIN-SYNC1:8.8.8.8:012345"))
        assertNull(SyncPairQr.decode("FIRSTSIN-SYNC1:192.168.1.20:123"))
    }
    @Test fun encryptedRoundTripAndUniqueNonce() {
        val text = "Frames: 60\nBitrate: 20 Mbps"
        val wire = SessionLogSync.seal("test-key", text)
        assertEquals(text, SessionLogSync.open("test-key", wire))
        assertNotEquals(wire, SessionLogSync.seal("test-key", text))
        assertFalse(wire.contains(text))
    }
    @Test fun wrongKeyAndTamperingFailClosed() {
        val wire = SessionLogSync.seal("test-key", "diagnostic")
        assertTrue(runCatching { SessionLogSync.open("wrong-key", wire) }.isFailure)
        val replacement = if(wire[20] == 'A') 'B' else 'A'
        val altered = wire.substring(0,20) + replacement + wire.substring(21)
        assertTrue(runCatching { SessionLogSync.open("test-key", altered) }.isFailure)
        assertTrue(runCatching { SessionLogSync.seal("test-key", "x".repeat(SessionLogSync.MAX_BYTES + 1)) }.isFailure)
    }
    @Test fun completeBundleRetainsEveryNamedSectionThroughEncryptedTransfer() {
        val sections = listOf(
            "redacted_session_one.log" to "first session",
            "performance_session_one.csv" to "elapsed_ms,received_kbps\n1000,15000",
            "redacted_session_two.log" to "second session",
            "performance_session_two.csv" to "elapsed_ms,received_kbps\n1000,20000",
            "controller-diagnostics.txt" to "Hardware HID polling rate: Unavailable",
            "redacted_nixani-psn-log.txt" to "PSN diagnostics",
            "redacted_crash-history.txt" to "crash diagnostics"
        )
        val bundle = SessionLogSync.bundleText(sections)
        assertTrue(SessionLogSync.isBundle(bundle))
        val qrText = sections.joinToString("\n\n") { (name, body) -> "== $name ==\n$body" }
        assertEquals(qrText, bundle.substringAfter("END TABLE OF CONTENTS\n\n"))
        val phone = SessionLogSync.withContents(bundle + "\n\n===== RECEIVER PHONE: redacted nixani-psn-log =====\nabc\n")
        assertTrue(phone.contains("RECEIVER PHONE PSN log: 4 bytes"))
        assertEquals(phone, SessionLogSync.withContents(phone))
        assertEquals(bundle, SessionLogSync.wrapCombinedText(qrText))
        assertFalse(SessionLogSync.isBundle("legacy session log"))
        sections.forEach { (name, body) -> assertTrue(bundle.contains("== ${name} ==\n" + body)) }
        assertEquals(bundle, SessionLogSync.open("test-key", SessionLogSync.seal("test-key", bundle)))
        assertTrue(runCatching { SessionLogSync.bundleText(listOf("large.log" to "é".repeat(SessionLogSync.MAX_BUNDLE_BYTES / 2))) }.isFailure)
    }
    @Test fun storeCompleteBundleAtomicallyAndDeduplicateWithoutEvictingLocalLogs() {
        val directory = java.nio.file.Files.createTempDirectory("firstsin-received-test").toFile()
        try {
            val local = java.io.File(directory, "chiaki_session_2027-01-01_10-00-00-000.log")
                .apply { writeText("original local session") }
            val bundle = SessionLogSync.bundleText(listOf(
                "redacted_session.log" to "session",
                "performance_session.csv" to "1000,15000",
                "redacted_nixani-psn-log.txt" to "PSN",
                "redacted_crash-history.txt" to "crash"
            ))
            val wire = SessionLogSync.seal("paired-key", bundle)
            val received = SessionLogSync.open("paired-key", wire)
            assertTrue(SessionLogSync.storeReceived(directory, received) { true })
            assertTrue(SessionLogSync.storeReceived(directory, received) { true })
            val imported = directory.listFiles()!!.filter { it.name.startsWith("chiaki_session_synced_bundle_") }
            assertEquals(1, imported.size)
            assertEquals(bundle, imported.single().readText())
            assertEquals("original local session", local.readText())
            assertTrue(directory.listFiles()!!.none { it.extension == "tmp" })
            assertTrue(runCatching {
                SessionLogSync.storeReceived(directory, "revoked transfer") { false }
            }.isFailure)
            assertEquals(2, directory.listFiles()!!.size)
        } finally { directory.deleteRecursively() }
    }

    @Test fun largeCompleteBundleUsesAuthenticatedCompressedTransport() {
        val body = "sample diagnostic line\n".repeat(200000)
        val bundle = SessionLogSync.bundleText(listOf("session-one.log" to body, "session-two.log" to body))
        assertTrue(bundle.toByteArray().size > SessionLogSync.MAX_BYTES)
        val wire = SessionLogSync.sealCompressed("paired-key", bundle)
        assertEquals(bundle, SessionLogSync.openCompressed("paired-key", wire))
        assertTrue(runCatching { SessionLogSync.open("paired-key", wire) }.isFailure)
        assertTrue(runCatching { SessionLogSync.openCompressed("wrong-key", wire) }.isFailure)
    }

    @Test fun compressedCombinedReportIsNotTheStandalonePsnExcerpt() {
        val body = "session-performance-data 1000,15000\n".repeat(10000)
        val report = SessionLogSync.bundleText(listOf("session.log" to body, "performance.csv" to body, "psn.txt" to "PSN end"))
        assertTrue(report.length > 200000)
        assertEquals(report,SessionLogSync.openCompressed("test-key",SessionLogSync.sealCompressed("test-key",report)))
        assertTrue(report.endsWith("PSN end"))
    }

    @Test fun receiverHeaderIsBoundedAndDoesNotConsumeBody() {
        val reader = java.io.StringReader("LOGSYNC2 6\r\nabcdef")
        assertEquals("LOGSYNC2 6", SessionLogSync.readHeader(reader))
        assertEquals('a'.code, reader.read())
        assertNull(SessionLogSync.readHeader(java.io.StringReader("x".repeat(513) + "\n")))
        assertNull(SessionLogSync.readHeader(java.io.StringReader("unterminated")))
    }

    @Test fun receiveStorageLimitNeverDeletesExistingReports() {
        val directory = java.nio.file.Files.createTempDirectory("firstsin-received-limit").toFile()
        try {
            repeat(16) { index ->
                assertTrue(SessionLogSync.storeReceived(directory, "report $index") { true })
            }
            assertFalse(SessionLogSync.storeReceived(directory, "new report") { true })
            assertTrue(SessionLogSync.storeReceived(directory, "report 1") { true })
            assertEquals(16, directory.listFiles()!!.size)
        } finally { directory.deleteRecursively() }
    }
}

