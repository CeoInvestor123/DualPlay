// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.stream

/** Television Back during a stream: close an overlay, or leave only on a second press. */
internal object StreamBackPolicy {
	const val WINDOW_MS = 2000L

	enum class Result { DEFER, CLOSE_OVERLAY, ARM, EXIT }

	fun onBack(blockingDialog: Boolean, overlayOpen: Boolean, armedAtMs: Long, nowMs: Long): Result {
		if(blockingDialog) return Result.DEFER
		if(overlayOpen) return Result.CLOSE_OVERLAY
		if(armedAtMs > 0L && nowMs >= armedAtMs && nowMs - armedAtMs <= WINDOW_MS) return Result.EXIT
		return Result.ARM
	}
}
