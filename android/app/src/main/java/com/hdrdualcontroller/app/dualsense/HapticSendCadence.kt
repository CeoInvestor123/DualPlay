// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

/** Schedule start-to-start at 3000 Hz; Binder duration is part of, not added to, the period. */
internal object HapticSendCadence {
    fun nextAt(scheduledNs: Long, startedNs: Long, completedNs: Long, periodNs: Long): Long =
        maxOf(scheduledNs, startedNs + (periodNs * 2 + 2) / 3, completedNs)
}
