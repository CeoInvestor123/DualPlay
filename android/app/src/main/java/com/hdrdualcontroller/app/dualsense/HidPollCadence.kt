// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.dualsense

/** The HID Host request is synchronous. Schedule the next read from the
 * previous start, not from the end; retain a gap even if the request is slow.
 * This is request pacing, not the controller's hardware report rate.
 */
internal object HidPollCadence {
    fun failureDelayMs(failures: Int, recovering: Boolean): Long {
        val base = if (recovering) 100L else 200L
        return (base * (1L shl (failures - 1).coerceIn(0, 4))).coerceAtMost(1000L)
    }

    fun delayMs(elapsedMs: Long, interactive: Boolean, recovering: Boolean = true, bluetooth: Boolean = false): Long {
        val period = if (interactive) (if (recovering) (if (bluetooth) 16L else 20L) else (if (bluetooth) 28L else 35L)) else 150L
        // A slow Binder read already used its time slot. Keep a short output
        // window for triggers/rumble while avoiding a second full wait.
        val gap = when {
            // A very slow foreground Binder read already exceeded several slots.
            // Allow the output/rumble writer a wider gap, never during input recovery.
            bluetooth && interactive && !recovering && elapsedMs >= 100L -> 20L
            bluetooth && interactive && !recovering && elapsedMs >= period / 2 -> 12L
            bluetooth && interactive && !recovering -> 16L
            interactive && !recovering -> 20L
            interactive && recovering && bluetooth -> 8L
            else -> 10L
        }
        return (period - elapsedMs.coerceAtLeast(0L)).coerceAtLeast(gap)
    }
}
