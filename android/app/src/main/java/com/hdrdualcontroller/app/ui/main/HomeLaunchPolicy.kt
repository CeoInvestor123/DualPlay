// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.ui.main

/**
 * Home launch guards used by MainScreen and unit tests.
 * Token / PSN refresh failures must stay on the Home screen; TV focus is requested
 * only after the target is attached and laid out.
 */
internal object HomeLaunchPolicy {
	fun canRequestTvFocus(television: Boolean, attached: Boolean, laidOut: Boolean): Boolean =
		television && attached && laidOut

	fun refreshFailureMessage(error: Throwable): String =
		error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName.ifBlank { "PSN refresh failed" }

	fun shouldSkipDuplicateRefresh(alreadyLoading: Boolean): Boolean = alreadyLoading
}
