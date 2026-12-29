// SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

package com.hdrdualcontroller.app.session

/** 32-bit Amlogic boxes, including the Pocket TV, must hold 60 fps or FSR turns itself off. */
internal object FsrDevicePolicy {
	fun amlogic32(supported64BitAbis: Array<String>, hardware: String, board: String, manufacturer: String): Boolean {
		if(supported64BitAbis.isNotEmpty()) return false
		val blob = "$hardware $board $manufacturer".lowercase()
		return blob.contains("amlogic")
	}

	fun missedSixty(swapsPerSecond: Double, targetFps: Int, amlogic32: Boolean): Boolean =
		amlogic32 && targetFps >= 60 && swapsPerSecond < 57.0
}
