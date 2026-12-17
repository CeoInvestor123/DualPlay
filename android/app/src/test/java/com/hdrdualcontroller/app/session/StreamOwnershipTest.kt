// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamOwnershipTest {
    @Test fun noConcurrentSessionsEvenDuringTeardown() {
        val gate = StreamOwnership()
        val first = Any()
        val second = Any()
        assertEquals(StreamOwnership.Result.ACQUIRED, gate.acquire(first))
        assertEquals(StreamOwnership.Result.BUSY, gate.acquire(second))
        gate.markStopping(first)
        repeat(40) {
            assertEquals(StreamOwnership.Result.WAIT, gate.acquire(second))
            assertEquals(StreamOwnership.Result.WAIT, gate.acquire(first))
        }
        gate.release(second)
        assertEquals(StreamOwnership.Result.WAIT, gate.acquire(second))
        gate.release(first)
        assertEquals(StreamOwnership.Result.ACQUIRED, gate.acquire(second))
        gate.release(first)
        assertEquals(StreamOwnership.Result.BUSY, gate.acquire(first))
    }
}
