// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

/** Output scheduling only; not a hardware input polling rate. */
internal object HapticSendCadence {
    fun nextAt(scheduledNs: Long, completedNs: Long, periodNs: Long): Long =
        maxOf(scheduledNs, completedNs + periodNs / 2)
}
