// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL
package com.hdrdualcontroller.app.common

/** Firmware target, nickname, stream resolution and generic "PS4" are not hardware model evidence. */
enum class Ps4HardwareModel(val value: String, val label: String) {
    UNKNOWN("auto", "PS4"),
    STANDARD("standard", "PS4 / Slim"),
    PRO("pro", "PS4 Pro");

    companion object {
        fun fromValue(value: String?) = entries.firstOrNull { it.value == value } ?: UNKNOWN

        fun fromReportedType(hostType: String?): Ps4HardwareModel {
            val type = hostType?.trim()?.uppercase(java.util.Locale.ROOT) ?: return UNKNOWN
            return when {
                type in setOf("PS4 PRO", "PS4-PRO", "PLAYSTATION 4 PRO") ||
                    Regex("CUH-7[0-9]{3}[A-Z]?").matches(type) -> PRO
                type in setOf("PS4 SLIM", "PS4 STANDARD", "PS4 BASE", "PLAYSTATION 4 SLIM") ||
                    Regex("CUH-[12][0-9]{3}[A-Z]?").matches(type) -> STANDARD
                else -> UNKNOWN
            }
        }

        fun label(ps5: Boolean, confirmed: Ps4HardwareModel, live: Ps4HardwareModel,
            remembered: Ps4HardwareModel): String {
            if(ps5) return "PS5"
            return listOf(confirmed, live, remembered).firstOrNull { it != UNKNOWN }?.label ?: UNKNOWN.label
        }
    }
}
