// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.stream

/** IDs 0–2 keep the exact Rev 6 pacing semantics; no preference migration is needed. */
enum class LatencyProfile(val id: Int, val title: String, val detail: String) {
    ULTRA_LOW(2, "Ultra Low", "Immediate release; no extra client pacing delay."),
    LOW(1, "Low", "Up to 2 ms of early-frame smoothing."),
    BALANCED(0, "Balanced", "Up to 6 ms of early-frame smoothing."),
    STABLE(3, "Stable", "Up to 8 ms of smoothing during bursts, with no larger decoder queue.");

    companion object {
        fun fromId(id: Int): LatencyProfile = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}
