package com.hdrdualcontroller.app.sync

import org.junit.Assert.*
import org.junit.Test

class SessionLogSyncTest {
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
}
