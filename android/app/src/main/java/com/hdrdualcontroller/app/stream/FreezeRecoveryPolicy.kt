// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/**
 * DUALPLAY: Beta 43 occasional frozen screen. Beryl's CSV showed
 * release_gap_last_window_max_ms = 1111.49 with recovery_skips_total jumping
 * 153 -> 193 while packet loss stayed 0.00% and decode p95 stayed ~10 ms.
 * That is an IDR-wait stall: P-frames skipped until an intra picture resumes.
 */
internal object FreezeRecoveryPolicy
{
	const val BETA43_FREEZE_GAP_MS = 1111.49
	const val BETA43_RECOVERY_SKIP_JUMP = 40
	const val FREEZE_GAP_MS = 800.0
	const val SKIP_JUMP = 30

	fun isIdrWaitFreeze(
		releaseGapMs: Double,
		recoverySkipJump: Int,
		packetLossPct: Double,
		decodeP95Ms: Double
	): Boolean =
		releaseGapMs >= FREEZE_GAP_MS &&
			recoverySkipJump >= SKIP_JUMP &&
			packetLossPct <= 0.01 &&
			decodeP95Ms < 40.0

	fun matchesBeta43CsvSpike(
		releaseGapMs: Double,
		recoverySkipsBefore: Int,
		recoverySkipsAfter: Int,
		packetLossPct: Double,
		decodeP95Ms: Double
	): Boolean = isIdrWaitFreeze(
		releaseGapMs,
		recoverySkipsAfter - recoverySkipsBefore,
		packetLossPct,
		decodeP95Ms
	) && releaseGapMs >= 1100.0 && recoverySkipsBefore == 153 && recoverySkipsAfter == 193
}
