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


/** Monotonic, bounded picture recovery. Never rebuild on a silent video source. */
internal class PictureProgressWatchdog {
    enum class Action { NONE, KEYFRAME, REBUILD }
    private var lastReleased: Long? = null
    private var lastBytes: Long? = null
    private var stalledSince = 0L
    private var lastAction = 0L
    private var lastIngress = Long.MIN_VALUE
    private var requests = 0
    private var rebuilds = 0

    fun reset() {
        lastReleased = null
        lastBytes = null
        requests = 0
        rebuilds = 0
        lastIngress = Long.MIN_VALUE
    }

    fun sample(now: Long, released: Long, bytes: Long, eligible: Boolean): Action {
        if (!eligible) {
            reset()
            return Action.NONE
        }
        val previous = lastReleased
        if (previous == null || released > previous || released < previous) {
            stalledSince = now
            lastAction = now
            requests = 0
            rebuilds = 0
            lastIngress = Long.MIN_VALUE
        }
        if (lastBytes?.let { bytes > it } == true) lastIngress = now
        lastReleased = released
        lastBytes = bytes
        if (now - stalledSince < 2000 || now - lastAction < 2000) return Action.NONE
        val ingressFresh = lastIngress != Long.MIN_VALUE && now - lastIngress <= 1500
        if (requests >= 2 && rebuilds < 2 && ingressFresh && now - stalledSince >= 6000) {
            rebuilds++
            lastAction = now
            return Action.REBUILD
        }
        // A silent source is not evidence that MediaCodec needs an IDR.
        if ((ingressFresh && (requests < 4 || now - lastAction >= 10000)) || (released == 0L && requests < 2)) {
            requests++
            lastAction = now
            return Action.KEYFRAME
        }
        return Action.NONE
    }
}
