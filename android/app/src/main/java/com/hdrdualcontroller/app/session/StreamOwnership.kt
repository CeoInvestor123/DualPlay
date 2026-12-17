// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.session

/** Process-wide lease for the native Remote Play engine, including asynchronous teardown. */
internal class StreamOwnership {
    enum class Result { ACQUIRED, WAIT, BUSY }
    private var owner: Any? = null
    private var stopping = false

    @Synchronized fun acquire(candidate: Any): Result {
        if (owner == null) {
            owner = candidate
            stopping = false
            return Result.ACQUIRED
        }
        if (stopping) return Result.WAIT
        return if (owner === candidate) Result.ACQUIRED else Result.BUSY
    }

    @Synchronized fun markStopping(candidate: Any): Boolean {
        if (owner !== candidate) return false
        stopping = true
        return true
    }

    @Synchronized fun release(candidate: Any) {
        if (owner === candidate) {
            owner = null
            stopping = false
        }
    }
}
