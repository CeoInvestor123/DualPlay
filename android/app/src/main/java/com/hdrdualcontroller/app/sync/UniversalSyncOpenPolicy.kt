// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.sync

/**
 * Pure Universal Sync screen/state rules. Opening the pane must never throw:
 * Wi-Fi off, NSD missing, and multicast lock failures all become status text.
 */
internal object UniversalSyncOpenPolicy
{
	data class OpenState(
		val running: Boolean,
		val pairingCode: String,
		val status: String,
		val lastError: String?,
		val wifiAvailable: Boolean,
		val nsdAvailable: Boolean
	)

	fun initial(): OpenState = OpenState(
		running = false,
		pairingCode = "",
		status = "Not paired",
		lastError = null,
		wifiAvailable = true,
		nsdAvailable = true
	)

	fun opened(
		pairingCode: String,
		pairedName: String?,
		wifiAvailable: Boolean,
		nsdAvailable: Boolean,
		startError: String? = null
	): OpenState
	{
		val paired = !pairedName.isNullOrBlank()
		val status = when
		{
			startError != null && !wifiAvailable -> "Wi-Fi is off. Enter the other device IP to pair."
			startError != null && !nsdAvailable -> "Local discovery is unavailable. Enter the other device IP to pair."
			!wifiAvailable -> "Wi-Fi is off. Enter the other device IP to pair."
			!nsdAvailable -> "Local discovery is unavailable. Enter the other device IP to pair."
			paired -> "Paired · $pairedName"
			else -> "Not paired"
		}
		return OpenState(
			running = startError == null,
			pairingCode = pairingCode,
			status = status,
			lastError = startError,
			wifiAvailable = wifiAvailable,
			nsdAvailable = nsdAvailable
		)
	}

	fun canOpenWithoutCrash(wifiAvailable: Boolean, nsdAvailable: Boolean): Boolean
	{
		opened("000000", null, wifiAvailable, nsdAvailable)
		return true
	}
}
